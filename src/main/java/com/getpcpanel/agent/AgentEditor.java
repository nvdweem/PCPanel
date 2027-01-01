package com.getpcpanel.agent;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

import javax.annotation.Nullable;

import org.apache.commons.lang3.StringUtils;

import com.getpcpanel.agent.AgentPlaces.Place;
import com.getpcpanel.alerts.ConditionMigration;
import com.getpcpanel.commands.ActionReports;
import com.getpcpanel.commands.CommandDispatcher;
import com.getpcpanel.commands.CommandModule;
import com.getpcpanel.commands.Commands;
import com.getpcpanel.commands.CommandsType;
import com.getpcpanel.commands.PCPanelControlEvent;
import com.getpcpanel.commands.command.Command;
import com.getpcpanel.commands.command.DeviceAction;
import com.getpcpanel.commands.curve.CurveService;
import com.getpcpanel.commands.curve.Curves;
import com.getpcpanel.commands.meta.CommandKind;
import com.getpcpanel.device.provider.midi.template.TemplatePicture;
import com.getpcpanel.device.rest.DeviceResource;
import com.getpcpanel.profile.Profile;
import com.getpcpanel.profile.ProfileBanks;
import com.getpcpanel.profile.SaveService;
import com.getpcpanel.profile.dto.Bank;
import com.getpcpanel.profile.dto.ControlBanks;
import com.getpcpanel.profile.dto.CurveDefinition;
import com.getpcpanel.device.feedback.FeedbackOutputs;
import com.getpcpanel.device.feedback.FeedbackService;
import com.getpcpanel.integration.dialvalue.command.CommandSetDialValue;
import com.getpcpanel.integration.media.MediaPlayback;
import com.getpcpanel.profile.dto.KnobSetting;
import com.getpcpanel.profile.dto.LightingConfig;
import com.getpcpanel.profile.dto.OutputSetting;
import com.getpcpanel.profile.setup.ControlReferences;
import com.getpcpanel.profile.setup.SetupException;
import com.getpcpanel.profile.setup.SetupImporter;
import com.getpcpanel.profile.setup.SetupService;
import com.getpcpanel.profile.setup.dto.SetupPreview;
import com.getpcpanel.rest.EventBroadcaster;
import com.getpcpanel.rest.model.dto.ControlAssignmentsUpdateDto;
import com.getpcpanel.rest.model.dto.ProfileSettingsDto;

import io.quarkus.arc.All;
import jakarta.annotation.PostConstruct;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Event;
import jakarta.inject.Inject;
import jakarta.ws.rs.core.Response;
import lombok.extern.log4j.Log4j2;
import one.util.streamex.EntryStream;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * The changes an agent makes. Each is one undo step, goes through the same methods as the UI's changes, and is checked
 * first. One that adds actions that run things on this PC waits until the user agrees to it in the app
 * ({@link AgentRequests}), and is then only made if the actions it changes are still as they were.
 */
@Log4j2
@ApplicationScoped
public class AgentEditor {
    private static final int MAX_STEPS = 30;
    static final String ASKED = "The user has to agree to this in PCPanel first; get_request tells how it went";
    private static final int RUN_SECONDS = 5;
    /** How long an answer waits for what an action hears back, such as from Home Assistant. */
    static final long REPORT_MILLIS = 5_000;
    private static final int MAX_ACTIONS = 50;
    private static final int MAX_BANKS = 64;
    private static final int MAX_PROFILES = 100;
    private static final int MAX_CURVES = 64;
    private static final String COMMANDS = "commands";
    private static final String CHANGED_SINCE = "Something else changed since your last change, so only the user can take it back, in PCPanel";

    /** How a change went: made at once, or waiting for the user under {@code request}. */
    public record Change(String result, @Nullable String request) {
        static Change done(String result) {
            return new Change(result, null);
        }
    }

    /** A slot of a control on a profile, in one of its banks (null: the control's own actions, its first bank). */
    public record SlotRef(String serial, String profile, String control, Slot slot, @Nullable String bank) {
    }

    @Inject ObjectMapper mapper;
    @Inject @All List<CommandModule> modules;
    @Inject AgentPlaces places;
    @Inject AgentDoor door;
    @Inject AgentRequests requests;
    @Inject AgentLighting lighting;
    @Inject AgentConditions conditions;
    @Inject AgentSettings settings;
    @Inject AgentSilence silence;
    @Inject MediaPlayback mediaPlayback;
    @Inject CommandDispatcher dispatcher;
    @Inject SaveService saveService;
    @Inject DeviceResource resource;
    @Inject EventBroadcaster broadcaster;
    @Inject CurveService curveService;
    @Inject SetupService setups;
    @Inject FeedbackService feedback;
    @Inject Event<AgentChangedSettingsEvent> settingsChanged;

    /** The changes being made as one now; null while there are none. Guarded by this. */
    @Nullable private Together together;
    private ActionCatalog catalog;
    private ActionText text;
    private ControlReferences references;
    /** The undo steps agents made, last first. */
    private final Deque<Step> steps = new ArrayDeque<>();

    /** A change: the undo step in the save, when it changed something there, and what it changed outside the save. */
    private record Step(@Nullable Object saved, @Nullable Outside outside) {
    }

    /** Takes back what a change did outside the save, such as in a template's file. */
    interface Outside {
        /** Throws an {@link AgentException} when it can't be taken back (any more). */
        void check();

        void undo();

        /** The change in the save is taken back too. */
        void undone();
    }

    @PostConstruct
    void init() {
        List<Class<? extends Command>> types = modules.stream().flatMap(m -> m.commandTypes().stream()).toList();
        references = new ControlReferences(types);
        catalog = new ActionCatalog(mapper, types, references);
        text = new ActionText(mapper, references);
    }

    public ActionCatalog catalog() {
        return catalog;
    }

    ActionText text() {
        return text;
    }

    // ── Actions ───────────────────────────────────────────────────────────────

    public Change addAction(String agent, SlotRef where, ObjectNode action, @Nullable Integer position) {
        return changeSlots(agent, "Add " + label(action) + " to " + name(where), Map.of(where, slot -> {
            var actions = actions(slot);
            must(actions.size() < MAX_ACTIONS, "This slot has " + MAX_ACTIONS + " actions already");
            must(position == null || position >= 0 && position <= actions.size(), "There is no place " + position + "; the slot has " + actions.size() + " actions");
            actions.insert(position == null ? actions.size() : position, complete(where, action));
        }));
    }

    /** Changes the given fields of an action; the others stay as they are. */
    public Change changeAction(String agent, SlotRef where, int position, String type, ObjectNode fields) {
        return changeSlots(agent, "Change " + label(type) + " on " + name(where), Map.of(where, slot -> {
            var actions = actions(slot);
            var action = at(actions, position, type);
            var hidden = text.partlyHidden(action);
            fields.propertyNames().forEach(name -> {
                must(!hidden.contains(name), "You don't see all of " + name + ": it holds a password or key. Ask the user to change it in PCPanel");
                must(!Command.TYPE_PROPERTY.equals(name), "An action keeps its _type; remove it and add another one instead");
            });
            // only what the agent sends is checked: what it leaves alone may be something it can't see, or hold an older value
            var checked = fields.deepCopy().put(Command.TYPE_PROPERTY, type);
            catalog.complete(checked, where.slot().kind());
            actionCurves(checked);
            text.resolveControls(checked, place(where).ids());
            fields.propertyNames().forEach(name -> action.set(name, merged(action.path(name), checked.get(name), fields.get(name))));
        }));
    }

    /** A nested object of settings (how a dial's travel maps) keeps the values that weren't sent. */
    private static JsonNode merged(JsonNode before, JsonNode checked, JsonNode sent) {
        if (!(before instanceof ObjectNode old) || !(sent instanceof ObjectNode) || sent.has(COMMANDS)) {
            return checked;
        }
        var result = old.deepCopy();
        sent.propertyNames().forEach(name -> result.set(name, checked.get(name)));
        return result;
    }

    public Change removeAction(String agent, SlotRef where, int position, String type) {
        return changeSlots(agent, "Remove " + label(type) + " from " + name(where), Map.of(where, slot -> {
            at(actions(slot), position, type);
            actions(slot).remove(position);
        }));
    }

    /** Moves an action within its slot or to another one; {@code toPosition} null is the end. */
    public Change moveAction(String agent, SlotRef from, int position, String type, SlotRef to, @Nullable Integer toPosition) {
        var moved = new ObjectNode[1];
        Consumer<ObjectNode> take = slot -> {
            moved[0] = at(actions(slot), position, type);
            actions(slot).remove(position);
        };
        Consumer<ObjectNode> put = slot -> {
            var actions = actions(slot);
            must(actions.size() < MAX_ACTIONS, "This slot has " + MAX_ACTIONS + " actions already");
            must(toPosition == null || toPosition >= 0 && toPosition <= actions.size(), "There is no place " + toPosition + "; the slot has " + actions.size() + " actions");
            actions.insert(toPosition == null ? actions.size() : toPosition, moved[0]);
        };
        var changes = new LinkedHashMap<SlotRef, Consumer<ObjectNode>>();
        if (from.equals(to)) {
            changes.put(from, take.andThen(put));
        } else {
            must(from.serial().equals(to.serial()), "An action moves between controls of one device");
            must(from.slot().kind() == to.slot().kind(), "An action for turning can't move to a press, nor the other way round");
            changes.put(from, take);
            changes.put(to, put);
        }
        return changeSlots(agent, "Move " + label(type) + " from " + name(from) + " to " + name(to), changes);
    }

    /** Whether a slot's actions all run at once, or one per press in turn. */
    public Change setOrder(String agent, SlotRef where, CommandsType order) {
        must(where.slot() != Slot.turn, "Turning always runs every action");
        return changeSlots(agent, "Run " + name(where) + " " + (order == CommandsType.sequential ? "in sequence" : "all at once"),
                Map.of(where, slot -> slot.put("type", order.name())));
    }

    private ObjectNode complete(SlotRef where, ObjectNode action) {
        var result = action.deepCopy();
        must(!result.has(ActionText.HIDDEN), "This action holds a value you can't see; ask the user to add it in PCPanel, or use move_action");
        catalog.complete(result, where.slot().kind());
        actionCurves(result);
        text.resolveControls(result, place(where).ids());
        return result;
    }

    private static ArrayNode actions(ObjectNode slot) {
        return (ArrayNode) slot.get(COMMANDS);
    }

    /** The action at a place; its type is asked along, so a list that changed meanwhile isn't changed in the wrong place. */
    private ObjectNode at(ArrayNode actions, int position, String type) {
        if (position < 0 || position >= actions.size()) {
            throw new AgentException("There is no action " + position + "; the slot has " + actions.size() + " (counting from 0)");
        }
        var action = (ObjectNode) actions.get(position);
        var there = action.path(Command.TYPE_PROPERTY).asString("");
        must(there.equals(type) || there.equals(catalog.currentId(type)), "The action at " + position + " is " + there + ", not " + type + "; read the control again");
        return action;
    }

    private Change changeSlots(String agent, String summary, Map<SlotRef, Consumer<ObjectNode>> edits) {
        synchronized (this) {
            var before = new LinkedHashMap<SlotRef, ObjectNode>();
            var after = new LinkedHashMap<SlotRef, ObjectNode>();
            var runs = new ArrayList<String>();
            edits.forEach((where, edit) -> {
                var now = text.stored(commands(where));
                var next = now.deepCopy();
                edit.accept(next);
                text.read(next); // refuses what PCPanel can't read before anything is asked or changed
                before.put(where, now);
                after.put(where, next);
                text.addedRuns(now, next).forEach(run -> runs.add(name(where) + " " + run));
            });
            if (together != null) {
                together.keepApart(edits.keySet(), this::name);
            }
            if (runs.isEmpty()) {
                write(after);
                return Change.done("Done: " + summary);
            }
            if (together != null) {
                together.hold(summary, runs, before, after);
                return Change.done("Waits for the user: " + summary);
            }
            return held(agent, summary, runs, before, after);
        }
    }

    private Change held(String agent, String summary, List<String> runs, Map<SlotRef, ObjectNode> before, Map<SlotRef, ObjectNode> after) {
        var id = requests.hold(agent, door.agentId(), summary, runs, () -> {
            synchronized (this) {
                before.forEach((where, was) -> must(text.stored(commands(where)).equals(was), name(where) + " changed meanwhile, so nothing was done"));
                write(after);
                return "Done: " + summary;
            }
        });
        return new Change(ASKED, id);
    }

    // ── Several changes at once ───────────────────────────────────────────────

    /** The changes being made as one: those that run things on this PC are kept, to ask the user about them once. */
    private static final class Together {
        private final List<String> summaries = new ArrayList<>();
        private final List<String> runs = new ArrayList<>();
        private final Map<SlotRef, ObjectNode> before = new LinkedHashMap<>();
        private final Map<SlotRef, ObjectNode> after = new LinkedHashMap<>();

        void keepApart(Set<SlotRef> slots, Function<SlotRef, String> name) {
            slots.forEach(slot -> must(!before.containsKey(slot), name.apply(slot) + " has a change here already that the user has to agree to first; make this one afterwards"));
        }

        void hold(String summary, List<String> added, Map<SlotRef, ObjectNode> was, Map<SlotRef, ObjectNode> next) {
            summaries.add(summary);
            runs.addAll(added);
            before.putAll(was);
            after.putAll(next);
        }
    }

    /**
     * Makes several changes as one undo step: all of them, or none when one is refused. Those that run things on this PC
     * wait for the user together.
     */
    public Change together(String agent, List<Supplier<Change>> changes) {
        synchronized (this) {
            var group = new Together();
            var results = new ArrayList<String>();
            saveService.checkpoint();
            var before = saveService.lastStep();
            together = group;
            try {
                for (var change : changes) {
                    results.add(change.get().result());
                }
            } catch (RuntimeException e) {
                together = null;
                var made = madeSince(before);
                if (made != null) {
                    saveService.undo(made);
                    settingsChanged.fire(new AgentChangedSettingsEvent());
                }
                if (e instanceof AgentException) {
                    throw new AgentException("Nothing was changed, because of change " + results.size() + " (counting from 0): " + e.getMessage());
                }
                throw e;
            } finally {
                together = null;
            }
            var made = madeSince(before);
            if (made != null) {
                remember(new Step(made, null));
            }
            var result = String.join("\n", results);
            return group.runs.isEmpty() ? Change.done(result)
                    : new Change(result + "\n" + ASKED, held(agent, String.join("; ", group.summaries), group.runs, group.before, group.after).request());
        }
    }

    // ── Setups ────────────────────────────────────────────────────────────────

    /** Adds a setup to a device as a new profile. One with actions that run things on this PC waits for the user. */
    public Change importSetup(String agent, String device, ObjectNode setup) {
        var serial = places.find(device, null).serial();
        var json = setup.toString();
        SetupPreview preview;
        try {
            preview = setups.preview(serial, json);
        } catch (SetupException e) {
            throw new AgentException(e.getMessage());
        }
        var lacking = lacking(setup, preview.skipped());
        var runs = text.addedRuns(mapper.createObjectNode(), setup);
        if (runs.isEmpty()) {
            runs = preview.runs();
        }
        Supplier<Change> apply = () -> changing(() -> {
            try {
                var profile = setups.apply(serial, json, true);
                broadcaster.resend(serial);
                settingsChanged.fire(new AgentChangedSettingsEvent()); // it may bring curves
                return "Made profile " + profile.getName() + (preview.skipped().isEmpty() ? "" : "; left out, as this device lacks it: " + String.join(", ", preview.skipped()))
                       + (lacking.isEmpty() ? "" : "; without what was hidden from you, which the user has to fill in: " + String.join(", ", lacking));
            } catch (SetupException e) {
                throw new AgentException(e.getMessage());
            }
        });
        if (runs.isEmpty()) {
            return apply.get();
        }
        return new Change(ASKED, requests.hold(agent, door.agentId(), "Add profile " + preview.name() + " from a setup", runs, () -> apply.get().result()));
    }

    /** The controls of a setup whose actions lack what {@code export_setup} hid, each with those fields' names. */
    private static List<String> lacking(ObjectNode setup, List<String> skipped) {
        var result = new ArrayList<String>();
        setup.path("controls").properties().forEach(control -> {
            var fields = new LinkedHashSet<String>();
            control.getValue().findValues(ActionText.HIDDEN).forEach(names -> names.forEach(name -> fields.add(name.asString(""))));
            if (!fields.isEmpty() && !skipped.contains(control.getKey())) {
                result.add(control.getKey() + " (" + String.join(", ", fields) + ")");
            }
        });
        return result;
    }

    private void write(Map<SlotRef, ObjectNode> slots) {
        step(() -> slots.forEach((where, actions) -> {
            var place = place(where);
            var index = place.control(where.control());
            var commands = text.read(actions);
            var bank = bankIndex(place, index, where.bank());
            if (bank == 0) {
                ok(resource.setControlAssignments(place.serial(), place.profile().getName(), index, where.slot().update(commands)));
            } else {
                var banks = copy(place.profile().getBanks().get(index));
                where.slot().put(banks.getBanks().get(bank - 1), commands.getCommands().isEmpty() ? null : commands);
                setBanks(place, index, banks);
            }
        }));
    }

    @Nullable
    private com.getpcpanel.commands.Commands commands(SlotRef where) {
        var place = place(where);
        var index = place.control(where.control());
        must(place.slots(index).contains(where.slot()), where.control() + " has " + (place.slots(index).isEmpty() ? "no actions" : "only " + place.slots(index)));
        var bank = bankIndex(place, index, where.bank());
        return bank == 0 ? where.slot().of(place.profile(), index) : where.slot().of(place.profile().getBanks().get(index).getBanks().get(bank - 1));
    }

    private Place place(SlotRef where) {
        return places.find(where.serial(), where.profile());
    }

    private static int bankIndex(Place place, int control, @Nullable String bank) {
        if (StringUtils.isBlank(bank)) {
            return 0;
        }
        var index = ProfileBanks.indexOf(place.profile().getBanks().get(control), bank);
        must(index >= 0, "This control has no bank '" + bank + "'; add_bank adds it");
        return index;
    }

    private String name(SlotRef where) {
        var place = place(where);
        return where.slot().doing() + " " + place.label(place.control(where.control())) + " (" + where.profile()
               + (StringUtils.isBlank(where.bank()) ? "" : ", bank " + where.bank()) + ")";
    }

    String label(ObjectNode action) {
        return label(action.path(Command.TYPE_PROPERTY).asString(""));
    }

    private String label(String type) {
        var id = catalog.currentId(type);
        return id == null ? "an action" : "'" + catalog.actions().get(id).label() + "'";
    }

    // ── Running ───────────────────────────────────────────────────────────────

    /**
     * Runs an action right away, as a press, or as a dial at {@code level} (0–100); {@code control} is the one it runs for,
     * if any. One that runs things on this PC waits for the user, unless they let this agent do exactly this again.
     */
    public Change run(String agent, String agentId, @Nullable String device, @Nullable String control, ObjectNode action, @Nullable Integer level) {
        must(level == null || level >= 0 && level <= 100, "level is from 0 to 100");
        var type = catalog.currentId(action.path(Command.TYPE_PROPERTY).asString(null));
        var place = places.find(StringUtils.isBlank(device) && StringUtils.isBlank(control) && !isAboutDevice(type) ? places.any() : device, null);
        var index = StringUtils.isBlank(control) ? -1 : place.control(control);
        must(!action.has(ActionText.HIDDEN), "This action holds a value you can't see");
        var complete = action.deepCopy();
        var kind = level == null ? CommandKind.button : CommandKind.dial;
        must(level != null || type == null || List.of(catalog.actions().get(type).kinds()).contains(kind), "This action is for turning; give the level to set, 0 to 100");
        catalog.complete(complete, kind);
        text.resolveControls(complete, place.ids());
        var none = text.stored(null);
        var slot = none.deepCopy();
        actions(slot).add(complete);
        var commands = text.read(slot);
        var name = label(complete);
        var press = level == null ? commands : new Commands(List.of(new CommandSetDialValue(level, commands, false)), CommandsType.allAtOnce);
        var event = new PCPanelControlEvent(place.serial(), index, press, false, null, PCPanelControlEvent.Source.PRESS);
        var runs = text.addedRuns(none, slot);
        if (runs.isEmpty()) {
            return Change.done(runNow(agent, name, event));
        }
        var content = mapper.createObjectNode().put("device", place.serial()).put("control", index).put("level", level);
        content.set("actions", text.stored(commands));
        return requests.run(agent, agentId, "Run " + name + (level == null ? "" : " at " + level + "%") + " now", runs, content, () -> runNow(agent, name, event));
    }

    /** Whether an action does something to the device it runs on, so an agent has to say which when there are several. */
    private boolean isAboutDevice(@Nullable String type) {
        return type != null && (type.startsWith("device.") || DeviceAction.class.isAssignableFrom(references.typeOf(type)));
    }

    private String runNow(String agent, String name, PCPanelControlEvent event) {
        log.info("Agent '{}' runs {}", agent, name);
        try (var reports = ActionReports.listen()) {
            dispatcher.run(event).get(RUN_SECONDS, TimeUnit.SECONDS);
            var silent = silence.of(event.cmd(), false);
            var told = reports.outcomes(REPORT_MILLIS);
            return "Ran " + name + (silent.isEmpty() ? "" : ", but " + String.join("; ", silent)) + (told.isEmpty() ? "" : ". " + String.join("; ", told));
        } catch (TimeoutException e) {
            return "Started " + name + ", which is still busy";
        } catch (ExecutionException e) {
            throw new AgentException(name + " failed: " + e.getCause().getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AgentException("PCPanel is closing");
        }
    }

    // ── A control's settings and outputs ──────────────────────────────────────

    public Change setControlSettings(String device, @Nullable String profile, String control, ObjectNode patch) {
        catalog.check(patch, catalog.group("settings"), "settings");
        return changing(() -> {
            var place = places.find(device, profile);
            var index = place.control(control);
            if (patch.hasNonNull("curve")) {
                curve(patch.get("curve").asString(""));
            }
            var merged = patched(place.profile().getKnobSettings(index), patch, KnobSetting.class);
            must(merged.getMinTrim() < merged.getMaxTrim(), "minTrim is lower than maxTrim");
            ok(resource.setControlAssignments(place.serial(), place.profile().getName(), index, new ControlAssignmentsUpdateDto(null, null, null, null, null, merged, null)));
            return "Changed the settings of " + place.label(index);
        });
    }

    public Change setOutput(String device, @Nullable String profile, String control, ObjectNode patch) {
        catalog.check(patch, catalog.group("output"), "output");
        return changing(() -> {
            var place = places.find(device, profile);
            var index = place.control(control);
            must(place.descriptor().layout() != null, "This device's lights are set with set_lighting");
            var now = place.profile().getOutputData().get(index);
            var merged = patched(now == null ? new OutputSetting() : now, patch, OutputSetting.class);
            if (patch.hasNonNull("icon")) {
                must(AgentConditions.hasFace(place, index), "icon is for a button of a virtual device");
                must(TemplatePicture.hasIcon(merged.getIcon()), "There is no icon '" + merged.getIcon() + "'; it can be " + String.join(", ", TemplatePicture.icons()));
            }
            if (patch.has("condition")) {
                var condition = merged.getCondition();
                merged.setCondition(null);
                place.profile().getOutputData().put(index, merged);
                ConditionMigration.setLight(place.profile(), index, condition);
            }
            ok(resource.setOutput(place.serial(), place.profile().getName(), index, merged));
            if (patch.has("condition")) {
                broadcaster.resend(place.serial());
            }
            return "Changed what " + place.label(index) + " shows. " + shows(place, index);
        });
    }

    /** Gives a control another list of conditions and notifications: the profile's own, or the one of every profile. */
    public Change setConditions(String device, @Nullable String profile, String control, List<ObjectNode> lines, boolean every, @Nullable ObjectNode show) {
        return changing(() -> {
            mediaPlayback.awaitFirstRead(); // or the first condition asking for it would say that nothing plays
            return conditions.set(catalog, places.find(device, profile), control, lines, every, show);
        });
    }

    /** What a control's outputs show now with the profile's settings, in words. */
    private String shows(Place place, int index) {
        mediaPlayback.awaitFirstRead(); // or the first template asking for it would say that nothing plays
        var outputs = feedback.explain(place.serial(), place.profile(), index);
        if (outputs.isEmpty()) {
            return places.isConnected(place.serial()) ? "This control has nothing that can show it" : "The device isn't connected, so there is nothing to see yet";
        }
        return (place.isCurrent() ? "Now: " : "With this profile in use: ")
               + String.join("; ", outputs.stream().map(o -> !door.readsValues() && o.kind() != FeedbackOutputs.Kind.light ? o.kind() + " (" + withoutValue(o.why()) + ")" : o.kind() + (o.now() == null ? "" : " " + o.now().replace("\n", " / ")) + " (" + o.why() + ")").toList());
    }

    /** Why an output shows what it does, for an agent that doesn't get to see values. */
    static String withoutValue(String why) {
        return why.equals(FeedbackService.MUTED_TO_ZERO) ? "the level of its dial actions" : StringUtils.substringBefore(why, " gives ");
    }

    /** Checks the curves actions name for themselves, nested ones included. */
    private void actionCurves(JsonNode action) {
        action.findValues("dialParams").forEach(params -> curve(params.path("curve").asString("")));
    }

    private void curve(String id) {
        must(id.isBlank() || curveService.library().stream().anyMatch(c -> c.id().equals(id)), "There is no curve '" + id + "'; list_choices curves gives them");
    }

    /** {@code object} with the fields of {@code patch}; one that is null there goes back to its default. */
    private <T> T patched(T object, ObjectNode patch, Class<T> type) {
        ObjectNode tree = mapper.valueToTree(object);
        tree.remove("logarithmic"); // only repeats which curve it is, in an older spelling
        patch.properties().forEach(e -> {
            if (e.getValue().isNull()) {
                tree.remove(e.getKey());
            } else {
                tree.set(e.getKey(), e.getValue());
            }
        });
        return convert(tree, type);
    }

    private <T> T convert(JsonNode tree, Class<T> type) {
        try {
            return mapper.treeToValue(tree, type);
        } catch (JacksonException | IllegalArgumentException e) {
            throw new AgentException("PCPanel can't read this: " + e.getMessage());
        }
    }

    // ── Profiles ──────────────────────────────────────────────────────────────

    /** A new profile, empty or with everything {@code copyOf} has except which apps start it. */
    public Change createProfile(String device, String name, @Nullable String copyOf) {
        return changing(() -> {
            var place = places.find(device, copyOf);
            var tidy = newProfileName(place, name);
            must(place.device().getProfiles().size() < MAX_PROFILES, "This device has " + MAX_PROFILES + " profiles already");
            Profile profile;
            if (StringUtils.isBlank(copyOf)) {
                profile = new Profile(tidy, DeviceResource.defaultLightingFor(place.device()));
            } else {
                profile = convert(mapper.valueToTree(place.profile()), Profile.class);
                profile.setName(tidy);
                profile.setMainProfile(false);
                profile.setBaseLayer(false);
                profile.setActivateApplications(new ArrayList<>());
                profile.setActivationShortcut(null);
            }
            place.device().getProfiles().add(profile);
            saveService.save();
            broadcaster.resend(place.serial());
            return "Made profile " + tidy;
        });
    }

    private static String newProfileName(Place place, String name) {
        must(StringUtils.isNotBlank(name), "A profile needs a name");
        var tidy = SetupImporter.tidyName(name);
        must(place.device().getProfiles().stream().noneMatch(p -> p.getName().equalsIgnoreCase(tidy)), "There is a profile " + tidy + " already");
        return tidy;
    }

    public Change renameProfile(String device, String profile, String name) {
        return changing(() -> {
            var place = places.find(device, required(profile, "profile"));
            var tidy = newProfileName(place, name);
            ok(resource.renameProfile(place.serial(), place.profile().getName(), tidy));
            broadcaster.resend(place.serial());
            return "Renamed profile " + profile + " to " + tidy;
        });
    }

    public Change deleteProfile(String device, String profile) {
        return changing(() -> {
            var place = places.find(device, required(profile, "profile"));
            must(!place.isCurrent(), "This profile is in use; switch to another one first");
            ok(resource.deleteProfile(place.serial(), place.profile().getName()));
            broadcaster.resend(place.serial());
            return "Deleted profile " + profile;
        });
    }

    public Change orderProfiles(String device, List<String> order) {
        return changing(() -> {
            var place = places.find(device, null);
            order.forEach(name -> places.find(device, required(name, "profile")));
            ok(resource.reorderProfiles(place.serial(), order));
            broadcaster.resend(place.serial());
            return "Changed the order of the profiles";
        });
    }

    public Change switchProfile(String device, String profile) {
        return changing(() -> {
            var place = places.find(device, required(profile, "profile"));
            ok(resource.switchProfile(place.serial(), place.profile().getName()));
            return "Switched to profile " + profile;
        });
    }

    /** Null leaves a setting as it is. */
    public Change setProfileSettings(String device, @Nullable String profile, @Nullable Boolean main, @Nullable Boolean baseLayer,
            @Nullable List<String> activateApplications, @Nullable Boolean focusBackOnLost) {
        return changing(() -> {
            var place = places.find(device, profile);
            var now = ProfileSettingsDto.from(place.profile());
            ok(resource.setProfileSettings(place.serial(), now.name(), new ProfileSettingsDto(now.name(), main == null ? now.isMainProfile() : main,
                    baseLayer == null ? now.isBaseLayer() : baseLayer, focusBackOnLost == null ? now.focusBackOnLost() : focusBackOnLost,
                    activateApplications == null ? now.activateApplications() : activateApplications)));
            broadcaster.resend(place.serial());
            return "Changed the settings of profile " + now.name();
        });
    }

    // ── Banks ─────────────────────────────────────────────────────────────────

    /** Gives a control a further, empty bank; banks with one name on several controls are the same bank. */
    /** @param firstBank what the control's own actions, its first bank, are called; needed when they have no name yet and the profile has banks */
    public Change addBank(String device, @Nullable String profile, String control, String bank, @Nullable String firstBank) {
        return changing(() -> {
            var place = places.find(device, profile);
            var index = place.control(control);
            must(!place.slots(index).isEmpty(), "This control has no actions");
            must(StringUtils.isNotBlank(bank), "A bank needs a name");
            var name = StringUtils.left(bank.strip(), 64);
            var banks = copy(place.profile().getBanks().get(index));
            var others = ProfileBanks.order(place.profile());
            must(ProfileBanks.hasBanks(banks) || others.isEmpty() || StringUtils.isNotBlank(firstBank),
                    "Give firstBank too: the bank the control's own actions are for. The profile has " + String.join(", ", others));
            must(!ProfileBanks.hasBanks(banks) || StringUtils.isBlank(firstBank) || ProfileBanks.name(banks, 0).equalsIgnoreCase(firstBank.strip()),
                    "The control's first bank is called " + ProfileBanks.name(banks, 0) + " already; rename_bank changes that");
            if (!ProfileBanks.hasBanks(banks) && StringUtils.isNotBlank(firstBank)) {
                banks.setFirstName(StringUtils.left(firstBank.strip(), 64));
            }
            var own = ProfileBanks.name(banks, 0);
            must(!own.equalsIgnoreCase(name) && ProfileBanks.indexOf(banks, name) < 0, "This control has a bank " + name + " already");
            must(banks.getBanks().size() < MAX_BANKS, "This control has " + MAX_BANKS + " banks already");
            banks.setFirstName(own);
            var added = new Bank();
            added.setId(UUID.randomUUID().toString());
            added.setName(name);
            banks.getBanks().add(added);
            setBanks(place, index, banks);
            return "Added bank " + name + " to " + place.label(index) + "; the actions it had are its bank " + own + ". The profile's banks: "
                   + String.join(", ", ProfileBanks.order(places.find(device, profile).profile())) + withoutBank(places.find(device, profile), name);
        });
    }

    /** Tells which controls with banks lack {@code bank}, and so do another one while it runs. */
    private static String withoutBank(Place place, String bank) {
        var without = EntryStream.of(new TreeMap<>(place.profile().getBanks()))
                                 .filterValues(b -> ProfileBanks.hasBanks(b) && ProfileBanks.indexOf(b, bank) < 0)
                                 .mapKeyValue((index, b) -> place.label(index) + " (" + ProfileBanks.name(b, 0) + ")")
                                 .joining(", ");
        return without.isEmpty() ? "" : ". While " + bank + " runs, these do their first bank, as they don't have it: " + without;
    }

    /** Removes a bank and its actions from a control. Without further banks the control is as before it had any. */
    public Change removeBank(String device, @Nullable String profile, String control, String bank) {
        return changing(() -> {
            var place = places.find(device, profile);
            var index = place.control(control);
            var at = bankIndex(place, index, required(bank, "bank"));
            must(at > 0, "This is the control's first bank, which holds its own actions; put another bank before it with order_banks");
            var banks = copy(place.profile().getBanks().get(index));
            banks.getBanks().remove(at - 1);
            if (banks.getBanks().isEmpty()) {
                banks.setFirstName(null);
            }
            setBanks(place, index, banks);
            return "Removed bank " + bank + " from " + place.label(index);
        });
    }

    public Change renameBank(String device, @Nullable String profile, String bank, String name) {
        return changing(() -> {
            var place = places.find(device, profile);
            must(StringUtils.isNotBlank(name) && name.length() <= 64, "A bank's name has 1 to 64 characters");
            var response = resource.renameBank(place.serial(), place.profile().getName(), new DeviceResource.BankRenameDto(bank, name));
            must(response.getStatus() != Response.Status.CONFLICT.getStatusCode(), "There is no bank " + bank + ", or there is a bank " + name + " already");
            return "Renamed bank " + bank + " to " + name.strip();
        });
    }

    public Change orderBanks(String device, @Nullable String profile, List<String> order) {
        return changing(() -> {
            var place = places.find(device, profile);
            ok(resource.orderBanks(place.serial(), place.profile().getName(), order));
            return "The banks are now in this order: " + String.join(", ", ProfileBanks.order(place.profile()));
        });
    }

    private ControlBanks copy(@Nullable ControlBanks banks) {
        return banks == null ? new ControlBanks() : convert(mapper.valueToTree(banks), ControlBanks.class);
    }

    private void setBanks(Place place, int index, ControlBanks banks) {
        ok(resource.setControlAssignments(place.serial(), place.profile().getName(), index, new ControlAssignmentsUpdateDto(null, null, null, null, null, null, banks)));
    }

    // ── Lights and curves ─────────────────────────────────────────────────────

    public Change setLighting(String device, @Nullable String profile, ObjectNode patch) {
        return changing(() -> {
            var place = places.find(device, profile);
            LightingConfig next = lighting.patched(catalog, place, patch, this::curve);
            ConditionMigration.takeMuted(place.profile(), next);
            if (place.isCurrent()) {
                ok(resource.setLighting(place.serial(), next));
            } else {
                place.profile().setLightingConfig(next);
                saveService.save();
                broadcaster.resend(place.serial());
            }
            return "Changed the lights of profile " + place.profile().getName();
        });
    }

    /** Changes settings of PCPanel itself. A rule for focus volume that runs things on this PC waits for the user. */
    public Change setSettings(String agent, ObjectNode patch) {
        synchronized (this) {
            var next = settings.checked(catalog, patch);
            var rules = settings.now(catalog).path(AgentSettings.FOCUS_RULES);
            must(!next.has(AgentSettings.FOCUS_RULES) || text.show(rules).findValue(ActionText.HIDDEN) == null,
                    "A rule in " + AgentSettings.FOCUS_RULES + " holds a password or key you don't see, so only the user can change the rules, in PCPanel");
            var names = String.join(", ", next.propertyNames());
            Supplier<Change> apply = () -> changing(() -> {
                settings.save(next);
                settingsChanged.fire(new AgentChangedSettingsEvent());
                return "Changed " + names;
            });
            var runs = next.has(AgentSettings.FOCUS_RULES) ? text.addedRuns(rules, next.get(AgentSettings.FOCUS_RULES)) : List.<String>of();
            if (runs.isEmpty()) {
                return apply.get();
            }
            return new Change(ASKED, requests.hold(agent, door.agentId(), "Change " + names, runs.stream().map(run -> "Focus volume rule: " + run).toList(), () -> {
                synchronized (this) {
                    must(settings.now(catalog).path(AgentSettings.FOCUS_RULES).equals(rules), "The rules changed meanwhile, so nothing was done");
                    return apply.get().result();
                }
            }));
        }
    }

    /** Adds a curve to the library, or changes the one of that id for every control using it. */
    public Change saveCurve(CurveDefinition curve) {
        must(curve.id() != null && curve.id().matches("[\\w-]{1,64}"), "A curve's id has 1 to 64 letters, digits, - and _");
        if (curve.mode() == com.getpcpanel.profile.dto.CurveMode.points) {
            var points = curve.points();
            must(points.size() >= 2 && points.size() <= 32, "A curve has 2 to 32 points");
            for (var i = 0; i < points.size(); i++) {
                var p = points.get(i);
                must(p.x() >= 0 && p.x() <= 1 && p.y() >= 0 && p.y() <= 1, "A point's x and y are from 0 to 1");
                must(i == 0 || p.x() > points.get(i - 1).x(), "The points go from low to high x");
            }
        } else {
            must(curve.amount() >= -100 && curve.amount() <= 100, "amount is from -100 to 100");
        }
        return changing(() -> {
            var library = new ArrayList<>(curveService.library());
            library.removeIf(c -> c.id().equals(curve.id()));
            must(library.size() < MAX_CURVES, "The library has " + MAX_CURVES + " curves already");
            library.add(curve);
            saveService.get().setCurves(Curves.userCurves(library));
            saveService.save();
            settingsChanged.fire(new AgentChangedSettingsEvent());
            return "Saved curve " + curve.name() + ", which gives " + AgentChoices.gives(curve);
        });
    }

    /** Removes a curve from the library; a built-in one goes back to how it was, and controls using another run straight through. */
    public Change deleteCurve(String id) {
        return changing(() -> {
            var library = new ArrayList<>(saveService.get().getCurves());
            must(library.removeIf(c -> c.id().equals(id)), "There is no curve of your own '" + id + "'");
            saveService.get().setCurves(library);
            saveService.save();
            settingsChanged.fire(new AgentChangedSettingsEvent());
            return "Removed curve " + id;
        });
    }

    // ── Undo ──────────────────────────────────────────────────────────────────

    /** Takes back the last change an agent made, if nothing changed since. */
    @SuppressWarnings("ObjectEquality")
    public Change undo() {
        synchronized (this) {
            var last = steps.peekFirst();
            must(last != null, "There is no change of yours to take back");
            if (last.outside() != null) {
                last.outside().check();
            }
            saveService.checkpoint(); // an edit still to be written counts as a change since
            must(last.saved() == null || last.saved() == saveService.lastStep(), CHANGED_SINCE);
            if (last.outside() != null) {
                last.outside().undo(); // before the save, whose devices then open on it
            }
            must(last.saved() == null || saveService.undo(last.saved()), CHANGED_SINCE);
            steps.removeFirst();
            if (last.outside() != null) {
                last.outside().undone();
                return Change.done("Took back your last change of a template");
            }
            settingsChanged.fire(new AgentChangedSettingsEvent());
            return Change.done("Took back: " + String.join("; ", saveService.lastChange()));
        }
    }

    Change changing(Supplier<String> change) {
        synchronized (this) {
            var result = new String[1];
            step(() -> result[0] = change.get());
            return Change.done(result[0]);
        }
    }

    /** Makes a change that is (also) outside the save, which {@code outside} takes back. */
    Change changing(Supplier<String> change, Outside outside) {
        synchronized (this) {
            var result = new String[1];
            var saved = saving(() -> result[0] = change.get());
            remember(new Step(saved, outside));
            return Change.done(result[0]);
        }
    }

    /** Makes a change as an undo step of its own, and remembers it for {@link #undo()}. */
    private void step(Runnable change) {
        var saved = saving(change);
        if (saved != null) {
            remember(new Step(saved, null));
        }
    }

    private void remember(Step step) {
        steps.addFirst(step);
        while (steps.size() > MAX_STEPS) {
            steps.removeLast();
        }
    }

    /** Makes a change apart from other undo steps; answers its step in the save, null when nothing there changed. */
    @Nullable
    private Object saving(Runnable change) {
        if (together != null) { // the whole of it is one step
            change.run();
            return null;
        }
        saveService.checkpoint();
        var before = saveService.lastStep();
        try {
            change.run();
        } finally {
            saveService.checkpoint();
        }
        return madeSince(before);
    }

    /** The step in the save made after {@code before}; null when nothing there changed. */
    @Nullable
    @SuppressWarnings("ObjectEquality")
    private Object madeSince(@Nullable Object before) {
        saveService.checkpoint();
        var now = saveService.lastStep();
        return now == before ? null : now;
    }

    private static void ok(Response response) {
        if (response.getStatus() >= 400) {
            log.warn("A change an agent asked for was refused: {}", response.getStatus());
            throw new AgentException("PCPanel refused this change");
        }
    }

    private static String required(@Nullable String value, String what) {
        must(StringUtils.isNotBlank(value), "Say which " + what);
        return value;
    }

    private static void must(boolean right, String otherwise) {
        if (!right) {
            throw new AgentException(otherwise);
        }
    }
}
