package com.getpcpanel.agent;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.StreamSupport;

import javax.annotation.Nullable;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.getpcpanel.agent.AgentEditor.Change;
import com.getpcpanel.agent.AgentPlaces.Place;
import com.getpcpanel.agent.dto.AgentRequestDto;
import com.getpcpanel.commands.PCPanelControlEvent;
import com.getpcpanel.commands.TakeoverPendingEvent;
import com.getpcpanel.device.Device;
import com.getpcpanel.device.DeviceHolder;
import com.getpcpanel.device.provider.pcpanel.DeviceCommunicationHandler.ButtonPressEvent;
import com.getpcpanel.device.provider.pcpanel.DeviceCommunicationHandler.KnobRotateEvent;
import com.getpcpanel.profile.BaseLayerService;
import com.getpcpanel.profile.SaveService;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Event;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Inject;
import lombok.extern.log4j.Log4j2;

/** Uses a control for an agent as if the user did, through the same events as the device's own, and tells what it started. */
@Log4j2
@ApplicationScoped
public class AgentSimulator {
    static final int MAX_STEPS = 20;
    /** Longer than a button's contact-bounce filter can be, so each edge counts. */
    private static final int EDGE_MILLIS = 230;
    private static final int MARGIN_MILLIS = 100;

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

    /** Uses a control of a connected device; one whose actions run things on this PC waits for the user, every time. */
    public Change use(String agent, @Nullable String device, String control, Use use, @Nullable Integer level, @Nullable Integer steps) {
        var place = places.find(device, null);
        var index = place.control(control);
        var connected = devices.getDevice(place.serial()).orElseThrow(() -> new AgentException("This device isn't connected"));
        check(place, index, use, connected.sendsSteps(index), level, steps);
        var actions = actions(place.serial(), place, index, use);
        var none = editor.text().stored(null);
        var runs = actions.stream().flatMap(a -> editor.text().addedRuns(none, a).stream()).toList();
        var name = use.text + " " + place.label(index);
        if (runs.isEmpty()) {
            return Change.done(perform(agent, name, connected, index, use, level, steps));
        }
        return new Change(AgentEditor.ASKED, requests.hold(AgentRequestDto.Kind.run, agent, name + " now", runs, () -> {
            var now = places.find(place.serial(), null);
            if (!actions(place.serial(), now, index, use).equals(actions)) {
                throw new AgentException("What this control does changed meanwhile, so nothing was done");
            }
            return perform(agent, name, connected, index, use, level, steps);
        }));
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

    /** The actions the control may run now, in the bank it runs and with the base layer's where it has none. */
    private List<ObjectNode> actions(String serial, Place place, int index, Use use) {
        var profile = place.profile();
        return use.slots.stream().map(slot -> editor.text().stored(switch (slot) {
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
        try {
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
        } finally {
            recording = null;
        }
        return name + ": " + told(record);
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
        return "sequential".equals(stored.path("type").asText()) && stored.path("commands").size() > 1;
    }
}
