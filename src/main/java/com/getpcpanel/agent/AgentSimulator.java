package com.getpcpanel.agent;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.StreamSupport;

import javax.annotation.Nullable;

import com.getpcpanel.agent.AgentEditor.Change;
import com.getpcpanel.agent.AgentPlaces.Place;
import com.getpcpanel.commands.ActionReports;
import com.getpcpanel.commands.CommandDispatcher;
import com.getpcpanel.commands.PCPanelControlEvent;
import com.getpcpanel.commands.TakeoverPendingEvent;
import com.getpcpanel.device.Device;
import com.getpcpanel.device.DeviceHolder;
import com.getpcpanel.device.provider.pcpanel.DeviceCommunicationHandler.ButtonPressEvent;
import com.getpcpanel.device.provider.pcpanel.DeviceCommunicationHandler.KnobRotateEvent;
import com.getpcpanel.profile.BankService;
import com.getpcpanel.profile.BaseLayerService;
import com.getpcpanel.profile.SaveService;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Event;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Inject;
import lombok.extern.log4j.Log4j2;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/** Uses a control for an agent as if the user did, through the same events as the device's own, and tells what it started. */
@Log4j2
@ApplicationScoped
public class AgentSimulator {
    static final int MAX_STEPS = 20;
    /** Longer than a button's contact-bounce filter can be, so each edge counts. */
    private static final int EDGE_MILLIS = 230;
    private static final int MARGIN_MILLIS = 100;

    private static final List<Slot> BUTTON_SLOTS = List.of(Slot.press, Slot.doublePress, Slot.hold, Slot.release);

    /** What is done with a control. */
    public enum Use {
        press("Press", Slot.press, Slot.release),
        doublePress("Double press", Slot.press, Slot.doublePress, Slot.release),
        hold("Hold", Slot.press, Slot.hold, Slot.release),
        turn("Turn", Slot.turn);

        private final String text;
        private final List<Slot> slots;

        Use(String text, Slot... slots) {
            this.text = text;
            this.slots = List.of(slots);
        }
    }

    private record Recording(String serial, int control, List<PCPanelControlEvent> started, List<TakeoverPendingEvent> held) {
    }

    @Inject AgentEditor editor;
    @Inject AgentPlaces places;
    @Inject AgentRequests requests;
    @Inject BaseLayerService baseLayer;
    @Inject SaveService saveService;
    @Inject DeviceHolder devices;
    @Inject AgentSilence silence;
    @Inject BankService banks;
    @Inject CommandDispatcher dispatcher;
    @Inject Event<Object> events;
    @Nullable private volatile Recording recording;

    void onStarted(@Observes PCPanelControlEvent event) {
        var now = recording;
        if (now != null && now.serial().equals(event.serialNum()) && now.control() == event.knob()) {
            now.started().add(event);
        }
    }

    void onHeldBack(@Observes TakeoverPendingEvent event) {
        var now = recording;
        if (now != null && now.serial().equals(event.control().serialNum()) && now.control() == event.control().knob()) {
            now.held().add(event);
        }
    }

    /** Uses a control of a connected device; one whose actions run things on this PC waits for the user, unless they let this agent do exactly this again. */
    public Change use(String agent, String agentId, @Nullable String device, String control, Use use, @Nullable Integer level, @Nullable Integer steps) {
        var place = places.find(device, null);
        var index = place.control(control);
        var connected = devices.getDevice(place.serial()).orElseThrow(() -> new AgentException("This device isn't connected"));
        check(place, index, use, connected.sendsSteps(index), level, steps);
        var actions = guarded(place.serial(), place, index, use);
        var none = editor.text().stored(null);
        var runs = actions.stream().flatMap(a -> editor.text().addedRuns(none, a).stream()).toList();
        var profile = place.profile().getName();
        var bank = baseLayer.activeBankName(place.serial(), place.profile());
        var ownBank = baseLayer.activeBankName(place.serial(), place.profile(), index);
        var name = use.text + " " + place.label(index) + (ownBank == null ? "" : " in bank " + ownBank);
        if (runs.isEmpty()) {
            return Change.done(perform(agent, name, connected, index, use, level, steps));
        }
        var to = level != null ? " to " + level + "%" : steps != null ? " by " + steps + " steps" : "";
        var content = editor.mapper.createObjectNode().put("device", place.serial()).put("profile", profile).put("bank", bank).put("control", index)
                                   .put("use", use.name()).put("level", level).put("steps", steps);
        content.putArray("actions").addAll(actions);
        return requests.run(agent, agentId, name + to + " now", runs, content, () -> {
            if (!places.find(place.serial(), null).profile().getName().equals(profile)) {
                throw new AgentException("Another profile than " + profile + " is in use now, so nothing was done");
            }
            return inBank(place.serial(), profile, bank, () -> {
                if (!guarded(place.serial(), places.find(place.serial(), null), index, use).equals(actions)) {
                    throw new AgentException("What this control does changed meanwhile, so nothing was done");
                }
                return perform(agent, name, connected, index, use, level, steps);
            });
        });
    }

    /** Does {@code work} with the profile on the bank it was on when the agent asked, and puts back the one it is on now. */
    private synchronized String inBank(String serial, String profile, @Nullable String bank, Supplier<String> work) {
        var before = banks.active(serial, profile);
        if (bank == null || bank.equalsIgnoreCase(baseLayer.activeBankName(serial, places.find(serial, profile).profile()))) {
            return work.get();
        }
        banks.setActive(serial, profile, bank);
        try {
            return work.get();
        } finally {
            if (bank.equals(banks.active(serial, profile))) { // else the control itself switched to another one
                banks.setActive(serial, profile, before);
            }
        }
    }

    private static void check(Place place, int index, Use use, boolean sendsSteps, @Nullable Integer level, @Nullable Integer steps) {
        if (!place.slots(index).contains(use == Use.turn ? Slot.turn : Slot.press)) {
            throw new AgentException(place.label(index) + " can't be " + (use == Use.turn ? "turned" : "pressed"));
        }
        if (use != Use.turn) {
            if (level != null || steps != null) {
                throw new AgentException("level and steps are for turning");
            }
        } else if (sendsSteps) {
            if (level != null || steps == null || steps == 0 || Math.abs(steps) > MAX_STEPS) {
                throw new AgentException("This control turns in steps: give steps, 1 to " + MAX_STEPS + ", or below 0 to turn it down");
            }
        } else if (steps != null || level == null || level < 0 || level > 100) {
            throw new AgentException("Give the level to turn it to, 0 to 100");
        }
    }

    /**
     * The actions the user is asked about before {@code use}. For a button that is every way of pressing it: whether a press
     * counts as held or as the second of two depends on how long it takes and on what was pressed before, which the time
     * settings and an earlier press decide, not the agent's word for it.
     */
    private List<ObjectNode> guarded(String serial, Place place, int index, Use use) {
        return actions(serial, place, index, use == Use.turn ? use.slots : BUTTON_SLOTS);
    }

    /** The actions of the control's {@code slots} now, in the bank it runs and with the base layer's where it has none. */
    private List<ObjectNode> actions(String serial, Place place, int index, List<Slot> slots) {
        var profile = place.profile();
        return slots.stream().map(slot -> editor.text().stored(switch (slot) {
            case turn -> baseLayer.effectiveDial(serial, profile, index);
            case press -> baseLayer.effectiveButton(serial, profile, index);
            case doublePress -> baseLayer.effectiveDblButton(serial, profile, index);
            case hold -> baseLayer.effectiveHoldButton(serial, profile, index);
            case release -> baseLayer.effectiveReleaseButton(serial, profile, index);
        })).toList();
    }

    private synchronized String perform(String agent, String name, Device device, int index, Use use, @Nullable Integer level, @Nullable Integer steps) {
        log.info("Agent '{}' uses a control: {}", agent, name);
        var record = new Recording(device.getSerialNumber(), index, Collections.synchronizedList(new ArrayList<>()), Collections.synchronizedList(new ArrayList<>()));
        recording = record;
        try (var reports = ActionReports.listen()) {
            switch (use) {
                case turn -> turn(device, index, level, steps);
                case press -> press(device, index, EDGE_MILLIS);
                case doublePress -> {
                    press(device, index, EDGE_MILLIS / 2);
                    press(device, index, EDGE_MILLIS);
                }
                case hold -> press(device, index, saveService.get().getHoldInterval() + EDGE_MILLIS);
            }
            if (use == Use.press && saveService.get().isPreventClickWhenDblClick()) { // a press is only decided once no second one follows
                sleep(saveService.get().getDblClickInterval() + MARGIN_MILLIS);
            }
            var done = dispatcher.awaitIdle(AgentEditor.REPORT_MILLIS);
            var told = new ArrayList<>(reports.outcomes(AgentEditor.REPORT_MILLIS));
            if (!done) {
                told.add("PCPanel is still busy with actions");
            }
            return name + ": " + told(record) + (told.isEmpty() ? "" : ". " + String.join("; ", told));
        } finally {
            recording = null;
        }
    }

    private void turn(Device device, int index, @Nullable Integer level, @Nullable Integer steps) {
        var value = level == null ? Math.clamp(device.getKnobRotation(index) + steps, 0, 255) : Math.round(level * 255 / 100f);
        events.fire(new KnobRotateEvent(device.getSerialNumber(), index, value, false, steps));
    }

    private void press(Device device, int index, long millis) {
        events.fire(new ButtonPressEvent(device.getSerialNumber(), index, true));
        try {
            sleep(millis);
        } finally {
            events.fire(new ButtonPressEvent(device.getSerialNumber(), index, false));
        }
        sleep(EDGE_MILLIS);
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AgentException("PCPanel is closing");
        }
    }

    private String told(Recording record) {
        var parts = new ArrayList<String>();
        for (var event : List.copyOf(record.started())) {
            var slot = switch (event.source()) {
                case DIAL -> Slot.turn;
                case PRESS -> Slot.press;
                case HOLD -> Slot.hold;
                case RELEASE -> Slot.release;
            };
            var stored = editor.text().stored(event.cmd());
            var names = StreamSupport.stream(stored.path("commands").spliterator(), false).map(a -> editor.label((ObjectNode) a)).collect(Collectors.joining(", "));
            parts.add(slot.doing() + " started " + names + (inSequence(stored) ? " (the next of these)" : ""));
            parts.addAll(silence.of(event.cmd(), isHeldLevel(event)));
        }
        if (!record.held().isEmpty()) {
            parts.add("Not changed, as 'No volume jumps' waits until the control reaches " + Math.round(record.held().getLast().position() * 100 / 255f) + "%");
        }
        return parts.isEmpty() ? "it has no action for that, so nothing happened" : String.join("; ", parts);
    }

    /** Whether new sound gets the control's level: a control that sends steps has no position to give. */
    private static boolean isHeldLevel(PCPanelControlEvent event) {
        return event.source() == PCPanelControlEvent.Source.DIAL && (event.vol() == null || event.vol().steps() == null);
    }

    private static boolean inSequence(JsonNode stored) {
        return "sequential".equals(stored.path("type").asString("")) && stored.path("commands").size() > 1;
    }
}
