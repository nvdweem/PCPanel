package com.getpcpanel.agent;

import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Stream;

import javax.annotation.Nullable;

import org.apache.commons.lang3.StringUtils;
import org.eclipse.microprofile.config.inject.ConfigProperty;

import com.getpcpanel.agent.AgentEditor.SlotRef;
import com.getpcpanel.agent.AgentPlaces.Place;
import com.getpcpanel.commands.Commands;
import com.getpcpanel.commands.CommandsType;
import com.getpcpanel.commands.command.Command;
import com.getpcpanel.commands.meta.CommandKind;
import com.getpcpanel.agent.rest.AgentAddress;
import com.getpcpanel.device.DeviceHolder;
import com.getpcpanel.device.feedback.FeedbackOutputs;
import com.getpcpanel.device.feedback.FeedbackService;
import com.getpcpanel.integration.media.MediaPlayback;
import com.getpcpanel.profile.BaseLayerService;
import com.getpcpanel.profile.ProfileBanks;
import com.getpcpanel.profile.SaveService;
import com.getpcpanel.profile.dto.Bank;
import com.getpcpanel.profile.dto.CurveDefinition;
import com.getpcpanel.profile.dto.KnobSetting;
import com.getpcpanel.profile.setup.SetupService;
import com.getpcpanel.profile.setup.dto.SetupExportRequest;
import com.getpcpanel.util.io.FileUtil;

import io.quarkiverse.mcp.server.ImageContent;
import io.quarkiverse.mcp.server.Tool;
import io.quarkiverse.mcp.server.ToolArg;
import io.quarkiverse.mcp.server.ToolResponse;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.ws.rs.WebApplicationException;

import lombok.extern.log4j.Log4j2;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * The tools of the MCP server at {@code /mcp}, with which an agent the user let in configures PCPanel. Each checks again
 * that the agent is still let in. They read and change what the UI's Home and control pages do; passwords and keys are
 * left out of what they give, and an action that runs things on this PC waits for the user ({@link AgentRequests}).
 */
@Log4j2
@ApplicationScoped
public class AgentTools {
    private static final String DEVICE = "The device's serial from get_overview; not needed with one device";
    private static final String PROFILE = "The profile's name; without it the one in use";
    private static final String CONTROL = "The control's id from get_overview, such as knob0";
    private static final String SLOT = "turn, press, doublePress, hold or release";
    private static final String BANK = "The bank's name; without it the control's own actions, which are its first bank";
    private static final String POSITION = "The action's place in the slot, counting from 0";
    private static final String TEMPLATE = "The template's id from get_midi";
    private static final String MIDI_DEVICE = "The MIDI device from get_midi";
    private static final String TYPE = "The _type of the action there, to be sure it is the right one";

    private static final int MAX_TOGETHER = 100;
    /** Within what agents wait for a tool to answer. */
    private static final int MAX_WAIT = 45;

    @Inject ObjectMapper mapper;
    @Inject AgentDoor door;
    @Inject AgentEditor editor;
    @Inject AgentPlaces places;
    @Inject AgentChoices choices;
    @Inject AgentLighting lighting;
    @Inject AgentConditions conditions;
    @Inject AgentSettings settings;
    @Inject AgentTemplates templates;
    @Inject AgentMidi midi;
    @Inject AgentSimulator simulator;
    @Inject AgentRequests requests;
    @Inject SaveService saveService;
    @Inject FeedbackService feedback;
    @Inject MediaPlayback mediaPlayback;
    @Inject BaseLayerService baseLayer;
    @Inject DeviceHolder devices;
    @Inject SetupService setups;
    @Inject FileUtil files;
    @Inject AgentAddress address;
    @ConfigProperty(name = "quarkus.application.version", defaultValue = "dev") String version;

    // ── Reading ───────────────────────────────────────────────────────────────

    @Tool(name = "get_overview", annotations = @Tool.Annotations(readOnlyHint = true, destructiveHint = false),
            description = "Start here: which PCPanel this is (version and data folder; tell them apart when several run), its devices (and midiDevicesToAdd: plugged in, for use_midi_template), their controls (id, what the user calls it, and its slots: turn, press, ...) and lights, and their profiles.")
    ToolResponse overview() {
        return answer(agent -> {
            var result = mapper.createObjectNode();
            result.putObject("pcpanel").put("version", version).put("dataFolder", files.getFile("").getPath()).put("address", address.mcp());
            var list = result.putArray("devices");
            saveService.get().getDevices().forEach((serial, save) -> {
                var device = list.addObject().put("device", serial).put("name", save.getDisplayName()).put("connected", places.isConnected(serial));
                if (places.descriptor(serial, save) == null || save.getProfiles().isEmpty()) {
                    return;
                }
                var place = places.find(serial, save.getProfiles().getFirst().getName());
                device.put("kind", place.descriptor().displayName()).put("profileInUse", save.getCurrentProfileName());
                var profiles = device.putArray("profiles");
                save.getProfiles().forEach(p -> {
                    var profile = profiles.addObject().put("name", p.getName());
                    if (p.isMainProfile()) {
                        profile.put("main", true);
                    }
                    if (p.isBaseLayer()) {
                        profile.put("baseLayer", true);
                    }
                    if (p.getActivateApplications() != null && !p.getActivateApplications().isEmpty()) {
                        profile.set("activateApplications", mapper.valueToTree(p.getActivateApplications()));
                        profile.put("focusBackOnLost", p.isFocusBackOnLost());
                    }
                });
                var controls = device.putArray("controls");
                indices(place).forEach(index -> {
                    var control = controls.addObject().put("control", place.ids().idOf(index)).put("name", place.label(index));
                    control.set("slots", mapper.valueToTree(place.slots(index)));
                    var textSize = midi.textSize(serial, place.ids().idOf(index));
                    if (textSize != null) {
                        control.put("text", textSize);
                    }
                });
                device.set("lights", mapper.valueToTree(lighting.names(place)));
            });
            var notAdded = midi.notAdded();
            if (!notAdded.isEmpty()) {
                result.set("midiDevicesToAdd", mapper.valueToTree(notAdded)); // add one with use_midi_template
            }
            return result;
        });
    }

    private static List<Integer> indices(Place place) {
        var result = new ArrayList<Integer>();
        if (place.descriptor().layout() != null) {
            place.descriptor().layout().items().forEach(i -> result.add(i.index()));
        } else {
            place.descriptor().analogInputs().forEach(a -> result.add(a.index()));
            place.descriptor().digitalInputs().forEach(d -> result.add(d.index()));
        }
        return result.stream().distinct().toList();
    }

    /** Those of {@code controls}, or all when none are named. */
    private static List<Integer> indices(Place place, @Nullable List<String> controls) {
        return isNamed(controls) ? controls.stream().map(place::control).distinct().toList() : indices(place);
    }

    private static boolean isNamed(@Nullable List<String> controls) {
        return controls != null && !controls.isEmpty();
    }

    @Tool(name = "get_guidelines", annotations = @Tool.Annotations(readOnlyHint = true, destructiveHint = false),
            description = "What makes a setup work well, and what tends to surprise people: layout, lights and testing, with what is special about the user's devices. Read it before making more than one change.")
    ToolResponse guidelines() {
        return answer(agent -> ToolResponse.success(AgentGuidelines.of(places.kinds())));
    }

    @Tool(name = "get_profile", annotations = @Tool.Annotations(readOnlyHint = true, destructiveHint = false),
            description = "What the controls of a profile do: per slot its actions in order, each control's banks, settings, what it shows, and its conditions and notifications, top line first. "
                          + "An action's 'hidden' names fields holding a password or key, which you don't get. A control with nothing runs the base layer profile's.")
    ToolResponse profile(@ToolArg(description = DEVICE, required = false) String device,
            @ToolArg(description = PROFILE, required = false) String profile,
            @ToolArg(description = "Only these controls, by id", required = false) List<String> controls) {
        return answer(agent -> {
            var place = places.find(device, profile);
            var result = mapper.createObjectNode().put("device", place.serial()).put("profile", place.profile().getName());
            result.set("banks", mapper.valueToTree(ProfileBanks.order(place.profile())));
            var list = result.putArray("controls");
            indices(place, controls).forEach(index -> {
                var node = show(place, index);
                if (!node.isEmpty() || isNamed(controls)) {
                    list.add(mapper.createObjectNode().put("control", place.ids().idOf(index)).put("name", place.label(index)).setAll(node));
                }
            });
            if (place.descriptor().layout() == null && !isNamed(controls)) {
                var logo = mapper.createObjectNode();
                conditions.show(editor.catalog(), place, "logo", logo);
                if (!logo.isEmpty()) {
                    result.set("logo", logo);
                }
            }
            return result;
        });
    }

    @Tool(name = "get_state", annotations = @Tool.Annotations(readOnlyHint = true, destructiveHint = false),
            description = "How a connected device is right now, to check your work: the profile in use and its active bank, where each dial and fader stands, the bank each control runs, "
                          + "and for a MIDI device what each light, display, ring, meter and motor fader was told to show, and why. "
                          + "settingsGive is there when its settings give something else now, as for a fader the user holds.")
    ToolResponse state(@ToolArg(description = DEVICE, required = false) String device,
            @ToolArg(description = "Only these controls, by id", required = false) List<String> controls,
            @ToolArg(description = "Only controls with actions or output settings of their own", required = false) Boolean onlySet) {
        return answer(agent -> {
            var place = places.find(device, null);
            var connected = devices.getDevice(place.serial()).orElseThrow(() -> new AgentException("This device isn't connected"));
            var result = mapper.createObjectNode().put("device", place.serial()).put("profileInUse", place.profile().getName());
            var activeBank = baseLayer.activeBankName(place.serial(), place.profile());
            if (activeBank != null) {
                result.put("activeBank", activeBank);
            }
            var values = door.readsValues();
            if (!values) {
                result.put("note", AgentDoor.NO_VALUES);
            }
            var list = result.putArray("controls");
            mediaPlayback.awaitFirstRead();
            for (var index : indices(place, controls)) {
                if (Boolean.TRUE.equals(onlySet) && !isSet(place, index)) {
                    continue;
                }
                var node = mapper.createObjectNode();
                if (values && connected.hasKnobRotation(index) && !connected.sendsSteps(index)) {
                    node.put("position", Math.round(connected.getKnobRotation(index) * 100 / 255f) + "%");
                }
                var bank = baseLayer.activeBankName(place.serial(), place.profile(), index);
                if (bank != null) {
                    node.put("bank", bank);
                }
                for (var output : feedback.explain(place.serial(), place.profile(), index)) {
                    if (!values && output.kind() != FeedbackOutputs.Kind.light) {
                        node.putObject(output.kind().name()).put("why", AgentEditor.withoutValue(output.why()));
                        continue;
                    }
                    var shown = node.putObject(output.kind().name()).put("shows", output.shown());
                    if (output.now() != null && !output.now().equals(output.shown())) {
                        shown.put("settingsGive", output.now());
                    }
                    shown.put("why", output.why());
                }
                if (!node.isEmpty() || isNamed(controls)) {
                    list.add(mapper.createObjectNode().put("control", place.ids().idOf(index)).put("name", place.label(index)).setAll(node));
                }
            }
            return result;
        });
    }

    private ObjectNode show(Place place, int index) {
        var node = mapper.createObjectNode();
        for (var slot : Slot.values()) {
            show(node, slot, slot.of(place.profile(), index), place);
        }
        var banks = place.profile().getBanks().get(index);
        if (ProfileBanks.hasBanks(banks)) {
            node.put("firstBank", ProfileBanks.name(banks, 0));
            var further = node.putArray("furtherBanks");
            for (var i = 0; i < banks.getBanks().size(); i++) {
                Bank bank = banks.getBanks().get(i);
                var shown = further.addObject().put("bank", ProfileBanks.name(banks, i + 1));
                for (var slot : Slot.values()) {
                    show(shown, slot, slot.of(bank), place);
                }
            }
        }
        var settings = changed(mapper.valueToTree(place.profile().getKnobSettings().getOrDefault(index, new KnobSetting())), mapper.valueToTree(new KnobSetting()));
        settings.remove("logarithmic");
        if (!settings.isEmpty()) {
            node.set("settings", settings);
        }
        var output = place.profile().getOutputData().get(index);
        if (output != null) {
            node.set("output", changed(mapper.valueToTree(output), mapper.createObjectNode()));
        }
        conditions.show(editor.catalog(), place, place.ids().idOf(index), node);
        return node;
    }

    private void show(ObjectNode target, Slot slot, @Nullable Commands commands, Place place) {
        if (commands == null || commands.getCommands().isEmpty()) {
            return;
        }
        target.set(slot.name(), editor.text().show(editor.text().stored(commands), place.ids()));
    }

    /** The values that aren't as they are without setting anything. */
    private static ObjectNode changed(ObjectNode now, ObjectNode fresh) {
        var result = now.deepCopy();
        now.properties().forEach(e -> {
            if (e.getValue().isNull() || e.getValue().equals(fresh.get(e.getKey()))) {
                result.remove(e.getKey());
            }
        });
        return result;
    }

    @Tool(name = "list_actions", annotations = @Tool.Annotations(readOnlyHint = true, destructiveHint = false),
            description = "Every action a control can do, by _type, with what it is for and whether it is for turning or pressing. describe_action gives its fields.")
    ToolResponse actions(@ToolArg(description = "Only actions for this slot: " + SLOT, required = false) Slot slot) {
        return answer(agent -> {
            var result = mapper.createArrayNode();
            editor.catalog().actions().forEach((id, meta) -> {
                var kinds = List.of(meta.kinds());
                if (slot == null || kinds.contains(slot.kind())) {
                    result.addObject().put(Command.TYPE_PROPERTY, id).put("name", meta.label()).put("about", about(id))
                          .set("for", mapper.valueToTree(kinds.stream().map(k -> k == CommandKind.dial ? "turning" : "pressing").toList()));
                }
            });
            return result;
        });
    }

    private String about(String action) {
        var note = choices.note(action);
        return editor.catalog().about(action) + (note == null ? "" : ". " + note);
    }

    @Tool(name = "describe_action", annotations = @Tool.Annotations(readOnlyHint = true, destructiveHint = false),
            description = "The fields of an action: what each is, its options, limits and default, where list_choices has values for it, and when a button's light that follows it is on.")
    ToolResponse describeAction(@ToolArg(description = "The action's _type from list_actions") String type) {
        return answer(agent -> {
            var catalog = editor.catalog();
            var id = catalog.currentId(type);
            if (id == null) {
                throw new AgentException("There is no action '" + type + "'; list_actions gives them");
            }
            var result = mapper.createObjectNode().put(Command.TYPE_PROPERTY, id).put("about", about(id));
            if (!catalog.lights(id).isEmpty()) {
                result.put("lights", catalog.lights(id));
            }
            result.set("fields", mapper.valueToTree(catalog.fieldsOf(id)));
            if (List.of(catalog.actions().get(id).kinds()).contains(CommandKind.dial)) {
                result.set("dialParams when turning", mapper.valueToTree(catalog.group("turning")));
            }
            if (catalog.fieldsOf(id).values().stream().anyMatch(f -> "positions".equals(f.path("is").asString("")))) {
                result.set("each position", mapper.valueToTree(catalog.group("position")));
            }
            return result;
        });
    }

    /** The groups of settings that aren't an action's. */
    public enum Settings {
        controlSettings, output, conditions, lighting, appSettings
    }

    @Tool(name = "describe_settings", annotations = @Tool.Annotations(readOnlyHint = true, destructiveHint = false),
            description = "The fields for set_control_settings (controlSettings), set_output (output), set_conditions (conditions), set_lighting (lighting) or set_settings (appSettings).")
    ToolResponse describeSettings(@ToolArg(description = "controlSettings, output, conditions, lighting or appSettings") Settings of) {
        return answer(agent -> {
            var catalog = editor.catalog();
            return switch (of) {
                case controlSettings -> catalog.group("settings");
                case output -> catalog.group("output");
                case appSettings -> catalog.group(AgentSettings.GROUP);
                case conditions -> mapper.createObjectNode().<ObjectNode>set("each line", mapper.valueToTree(catalog.group("condition")))
                                         .set("show", mapper.valueToTree(catalog.group("conditionsShow")));
                case lighting -> {
                    var result = mapper.createObjectNode();
                    result.set("lighting", mapper.valueToTree(catalog.group("lighting")));
                    result.put("lights", "In lighting: an object with settings for each light by its name, as get_overview lists them");
                    for (var light : List.of("knob", "slider", "sliderLabel", "logo")) {
                        result.set("a " + light + " light", mapper.valueToTree(catalog.group("light." + light)));
                    }
                    result.set("sensor", mapper.valueToTree(catalog.group("sensor")));
                    result.set("visualizer", mapper.valueToTree(catalog.group("visualizer")));
                    yield result;
                }
            };
        });
    }

    @Tool(name = "list_choices", annotations = @Tool.Annotations(readOnlyHint = true, destructiveHint = false),
            description = "What a field can be set to on this PC now, for a field whose description names 'choices'. An empty list says why. Of apps, value goes in an action, and focusName is what {{ focusApp.name }} gives. An app that isn't running may turn out to make sound under another name than its program's: check once it plays.")
    ToolResponse listChoices(@ToolArg(description = "What to list") AgentChoices.Source choices,
            @ToolArg(description = DEVICE, required = false) String device,
            @ToolArg(description = PROFILE, required = false) String profile,
            @ToolArg(description = "For templateVariables: the control the text is for", required = false) String control,
            @ToolArg(description = "For templateVariables: the slot the text is for", required = false) Slot slot,
            @ToolArg(description = "For templateVariables: what to look inside, such as audio; without it the first level", required = false) String path) {
        return answer(agent -> {
            if (choices == AgentChoices.Source.templateVariables) {
                door.mustReadValues("describe_templates tells what a text can hold");
                mediaPlayback.awaitFirstRead();
            }
            var needsDevice = choices == AgentChoices.Source.profiles || choices == AgentChoices.Source.banks || StringUtils.isNotBlank(control);
            return this.choices.list(choices, needsDevice ? places.find(device, profile) : null, control, slot, path);
        });
    }

    @Tool(name = "describe_templates", annotations = @Tool.Annotations(readOnlyHint = true, destructiveHint = false),
            description = "What a text with {{ }} or a condition can hold: apps and devices, mutes and volumes, playing media, who talks on Discord, OBS, Home Assistant, banks, sensors, the time and more. "
                          + "Without about: how to write one, the groups of values and the functions. With about: every value that is about it, also of an integration that isn't connected, and what there is now.")
    ToolResponse describeTemplates(@ToolArg(description = "A group's name, such as discord, or words, such as 'microphone muted'", required = false) String about,
            @ToolArg(description = "The control it is for, whose own values then show too", required = false) String control,
            @ToolArg(description = DEVICE, required = false) String device) {
        return answer(agent -> {
            mediaPlayback.awaitFirstRead();
            return templates.describe(about, StringUtils.isBlank(control) ? null : places.find(device, null), control);
        });
    }

    @Tool(name = "test_template", annotations = @Tool.Annotations(readOnlyHint = true, destructiveHint = false),
            description = "Tries a text or condition without changing anything: what it gives now, what each value in it is, and its mistakes with what to write instead. Use it before you put one on a control.")
    ToolResponse testTemplate(@ToolArg(description = "Such as '{{ name }} {{ percent }}%', or for a condition 'audio.defaultInput.muted'") String template,
            @ToolArg(description = "text or condition") AgentTemplates.Kind kind,
            @ToolArg(description = "The control it is for; needed for values about the control, such as percent, muted and audio.target", required = false) String control,
            @ToolArg(description = "For a field of an action: the slot the action is in", required = false) Slot slot,
            @ToolArg(description = DEVICE, required = false) String device) {
        return answer(agent -> {
            mediaPlayback.awaitFirstRead();
            return templates.test(template, kind, StringUtils.isBlank(control) ? null : places.find(device, null), control, slot);
        });
    }

    // ── Actions ───────────────────────────────────────────────────────────────

    @Tool(name = "add_action", annotations = @Tool.Annotations(destructiveHint = false),
            description = "Adds an action to a slot of a control. Fields you leave out get their default. An action that runs things on the PC waits until the user agrees in PCPanel.")
    ToolResponse addAction(@ToolArg(description = CONTROL) String control, @ToolArg(description = SLOT) Slot slot,
            @ToolArg(description = "The action: its _type and fields from describe_action") Map<String, Object> action,
            @ToolArg(description = "Where in the slot, counting from 0; without it at the end", required = false) Integer position,
            @ToolArg(description = BANK, required = false) String bank,
            @ToolArg(description = DEVICE, required = false) String device, @ToolArg(description = PROFILE, required = false) String profile) {
        return answer(agent -> editor.addAction(agent, slot(device, profile, control, slot, bank), object(action), position));
    }

    @Tool(name = "change_action", description = "Changes fields of an action; those you don't name stay as they are.")
    ToolResponse changeAction(@ToolArg(description = CONTROL) String control, @ToolArg(description = SLOT) Slot slot,
            @ToolArg(description = POSITION) int position, @ToolArg(description = TYPE) String type,
            @ToolArg(description = "The fields to change, with their new values") Map<String, Object> fields,
            @ToolArg(description = BANK, required = false) String bank,
            @ToolArg(description = DEVICE, required = false) String device, @ToolArg(description = PROFILE, required = false) String profile) {
        return answer(agent -> editor.changeAction(agent, slot(device, profile, control, slot, bank), position, type, object(fields)));
    }

    @Tool(name = "remove_action", description = "Removes an action from a slot.")
    ToolResponse removeAction(@ToolArg(description = CONTROL) String control, @ToolArg(description = SLOT) Slot slot,
            @ToolArg(description = POSITION) int position, @ToolArg(description = TYPE) String type,
            @ToolArg(description = BANK, required = false) String bank,
            @ToolArg(description = DEVICE, required = false) String device, @ToolArg(description = PROFILE, required = false) String profile) {
        return answer(agent -> editor.removeAction(agent, slot(device, profile, control, slot, bank), position, type));
    }

    @Tool(name = "move_action", description = "Moves an action within its slot, or to another slot, control or bank of the same profile. It keeps values you can't see.")
    ToolResponse moveAction(@ToolArg(description = CONTROL) String control, @ToolArg(description = SLOT) Slot slot,
            @ToolArg(description = POSITION) int position, @ToolArg(description = TYPE) String type,
            @ToolArg(description = "The control it goes to; without it the same one", required = false) String toControl,
            @ToolArg(description = "The slot it goes to; without it the same one", required = false) Slot toSlot,
            @ToolArg(description = "Its new place there, counting from 0; without it at the end", required = false) Integer toPosition,
            @ToolArg(description = BANK, required = false) String bank,
            @ToolArg(description = "The bank it goes to; without it the control's own actions", required = false) String toBank,
            @ToolArg(description = DEVICE, required = false) String device, @ToolArg(description = PROFILE, required = false) String profile) {
        return answer(agent -> editor.moveAction(agent, slot(device, profile, control, slot, bank), position, type,
                slot(device, profile, StringUtils.defaultIfBlank(toControl, control), toSlot == null ? slot : toSlot, toBank), toPosition));
    }

    @Tool(name = "set_slot_order", description = "Whether a press runs all of the slot's actions at once, or one per press in turn.")
    ToolResponse setOrder(@ToolArg(description = CONTROL) String control, @ToolArg(description = SLOT) Slot slot,
            @ToolArg(description = "true: one action per press, in turn") boolean inSequence,
            @ToolArg(description = BANK, required = false) String bank,
            @ToolArg(description = DEVICE, required = false) String device, @ToolArg(description = PROFILE, required = false) String profile) {
        return answer(agent -> editor.setOrder(agent, slot(device, profile, control, slot, bank), inSequence ? CommandsType.sequential : CommandsType.allAtOnce));
    }

    /** Whether a control has actions, in any bank, or settings for what it shows. */
    private static boolean isSet(Place place, int index) {
        var banks = place.profile().getBanks().get(index);
        return ProfileBanks.hasBanks(banks) || place.profile().getOutputData().get(index) != null
               || Stream.of(Slot.values()).anyMatch(slot -> Commands.hasCommands(slot.of(place.profile(), index)));
    }

    @Tool(name = "use_control", description = "Uses a control of a connected device as if the user pressed or turned it, to test what you set up, and tells which actions that started. "
                                             + "It does them for real, in the profile and bank in use now, and only when the user lets you run actions. The answer gives what Home Assistant or a web address said back. "
                                             + "When one of them runs things on the PC it waits until the user agrees in PCPanel; they can let you do exactly the same again without asking.")
    ToolResponse useControl(@ToolArg(description = CONTROL) String control, @ToolArg(description = "What to do with it") AgentSimulator.Use use,
            @ToolArg(description = "For turning a control with a position: where to turn it to, 0 to 100", required = false) Integer level,
            @ToolArg(description = "For turning a control without one, such as a jog wheel: how many steps, below 0 to turn it back", required = false) Integer steps,
            @ToolArg(description = DEVICE, required = false) String device) {
        return answer(agent -> {
            door.mustRunActions();
            return simulator.use(agent, door.agentId(), device, control, use, level, steps);
        });
    }

    @Tool(name = "run_action", description = "Does an action right away, without putting it on a control: set a volume, mute, switch a scene, ... Only when the user lets you run actions. "
                                            + "One that runs things on the PC waits until the user agrees in PCPanel; they can let you do exactly the same again without asking.")
    ToolResponse runAction(@ToolArg(description = "The action: its _type and fields from describe_action") Map<String, Object> action,
            @ToolArg(description = "For an action for turning, such as a volume: the level to set, 0 to 100", required = false) Integer level,
            @ToolArg(description = "The control it runs for, when that matters: for an action or text about 'this control'", required = false) String control,
            @ToolArg(description = DEVICE, required = false) String device) {
        return answer(agent -> {
            door.mustRunActions();
            return editor.run(agent, door.agentId(), device, control, object(action), level);
        });
    }

    /** What {@link #changeMany} can do, by the tool that does it on its own, with that tool's arguments. */
    private static final Map<String, List<String>> TOGETHER = Map.ofEntries(
            Map.entry("add_action", List.of("slot", "action", "position", "bank")),
            Map.entry("change_action", List.of("slot", "position", "type", "fields", "bank")),
            Map.entry("remove_action", List.of("slot", "position", "type", "bank")),
            Map.entry("set_slot_order", List.of("slot", "inSequence", "bank")),
            Map.entry("set_control_settings", List.of("settings")),
            Map.entry("set_output", List.of("output")),
            Map.entry("set_conditions", List.of("lines", "everyProfile", "show")),
            Map.entry("add_bank", List.of("bank", "firstBank")),
            Map.entry("remove_bank", List.of("bank")),
            Map.entry("rename_bank", List.of("bank", "name")),
            Map.entry("set_lighting", List.of("lighting")));
    /** Those of {@link #TOGETHER} that are about the whole profile. */
    private static final Set<String> WITHOUT_CONTROL = Set.of("rename_bank", "set_lighting");

    @Tool(name = "change_many", description = "Makes many changes to a profile at once: all of them, or none when one is refused, and undone as one. "
                                             + "Changes that run things on the PC are asked of the user together.")
    ToolResponse changeMany(@ToolArg(description = "The changes in order, each as {\"tool\": \"add_action\", \"control\": \"knob0\", ...} with the arguments of that tool. "
                                                   + "Tools: add_action, change_action, remove_action, set_slot_order, set_control_settings, set_output, set_conditions, add_bank, remove_bank, rename_bank, set_lighting") List<Map<String, Object>> changes,
            @ToolArg(description = DEVICE, required = false) String device, @ToolArg(description = PROFILE, required = false) String profile) {
        return answer(agent -> {
            if (changes.isEmpty() || changes.size() > MAX_TOGETHER) {
                throw new AgentException("Give 1 to " + MAX_TOGETHER + " changes");
            }
            return editor.together(agent, changes.stream().<Supplier<AgentEditor.Change>>map(change -> () -> one(agent, device, profile, object(change))).toList());
        });
    }

    private AgentEditor.Change one(String agent, @Nullable String device, @Nullable String profile, ObjectNode change) {
        var tool = change.path("tool").asString("");
        var arguments = TOGETHER.get(tool);
        if (arguments == null) {
            throw new AgentException("There is no tool '" + tool + "' here; use one of " + String.join(", ", new TreeSet<>(TOGETHER.keySet())));
        }
        change.propertyNames().forEach(name -> {
            if (!"tool".equals(name) && !("control".equals(name) && !WITHOUT_CONTROL.contains(tool)) && !arguments.contains(name)) {
                throw new AgentException(tool + " has no argument " + name + "; it has " + (WITHOUT_CONTROL.contains(tool) ? "" : "control, ") + String.join(", ", arguments));
            }
        });
        var control = WITHOUT_CONTROL.contains(tool) ? "" : needed(change, "control").asString("");
        var bank = change.path("bank").asString(null);
        Supplier<SlotRef> where = () -> slot(device, profile, control, slotOf(change), bank);
        return switch (tool) {
            case "add_action" -> editor.addAction(agent, where.get(), fields(change, "action"), change.hasNonNull("position") ? number(change, "position") : null);
            case "change_action" -> editor.changeAction(agent, where.get(), number(change, "position"), needed(change, "type").asString(""), fields(change, "fields"));
            case "remove_action" -> editor.removeAction(agent, where.get(), number(change, "position"), needed(change, "type").asString(""));
            case "set_slot_order" -> editor.setOrder(agent, where.get(), needed(change, "inSequence").asBoolean(false) ? CommandsType.sequential : CommandsType.allAtOnce);
            case "set_control_settings" -> editor.setControlSettings(device, profile, control, fields(change, "settings"));
            case "set_output" -> editor.setOutput(device, profile, control, fields(change, "output"));
            case "set_conditions" -> editor.setConditions(device, profile, control, lines(change), change.path("everyProfile").asBoolean(false),
                    change.hasNonNull("show") ? fields(change, "show") : null);
            case "remove_bank" -> editor.removeBank(device, profile, control, bank);
            case "rename_bank" -> editor.renameBank(device, profile, needed(change, "bank").asString(""), needed(change, "name").asString(""));
            case "set_lighting" -> editor.setLighting(device, profile, fields(change, "lighting"));
            default -> editor.addBank(device, profile, control, bank, change.path("firstBank").asString(null));
        };
    }

    private static JsonNode needed(ObjectNode change, String name) {
        if (!change.hasNonNull(name)) {
            throw new AgentException("Give " + name);
        }
        return change.get(name);
    }

    private static ObjectNode fields(ObjectNode change, String name) {
        if (needed(change, name) instanceof ObjectNode object) {
            return object;
        }
        throw new AgentException(name + " is an object");
    }

    private static List<ObjectNode> lines(ObjectNode change) {
        var result = new ArrayList<ObjectNode>();
        var lines = needed(change, "lines");
        if (!lines.isArray()) {
            throw new AgentException("lines is a list");
        }
        lines.forEach(line -> {
            if (!(line instanceof ObjectNode object)) {
                throw new AgentException("Each of lines is an object");
            }
            result.add(object);
        });
        return result;
    }

    private static int number(ObjectNode change, String name) {
        if (!needed(change, name).isInt()) {
            throw new AgentException(name + " is a whole number");
        }
        return change.get(name).asInt(0);
    }

    private static Slot slotOf(ObjectNode change) {
        var name = needed(change, "slot").asString("");
        return Stream.of(Slot.values()).filter(s -> s.name().equals(name)).findFirst().orElseThrow(() -> new AgentException("slot is " + SLOT));
    }

    /** With the bank null for the control's first one, so one slot always has one name. */
    private SlotRef slot(@Nullable String device, @Nullable String profile, String control, Slot slot, @Nullable String bank) {
        var place = places.find(device, profile);
        var index = place.control(control);
        var first = StringUtils.isBlank(bank) || ProfileBanks.indexOf(place.profile().getBanks().get(index), bank) == 0;
        return new SlotRef(place.serial(), place.profile().getName(), place.ids().idOf(index), slot, first ? null : bank);
    }

    // ── Settings, outputs, lights ─────────────────────────────────────────────

    @Tool(name = "set_control_settings", description = "Changes a control's settings (response curve, range, names on screen; describe_settings controlSettings). Null puts a field back to its default.")
    ToolResponse setControlSettings(@ToolArg(description = CONTROL) String control,
            @ToolArg(description = "The settings to change") Map<String, Object> settings,
            @ToolArg(description = DEVICE, required = false) String device, @ToolArg(description = PROFILE, required = false) String profile) {
        return answer(agent -> editor.setControlSettings(device, profile, control, object(settings)));
    }

    @Tool(name = "set_output", description = "Changes what a display, light, ring, meter or motor fader of a MIDI device shows (describe_settings output), and answers what it shows now with that. Null puts a field back to its default.")
    ToolResponse setOutput(@ToolArg(description = CONTROL) String control,
            @ToolArg(description = "The settings to change") Map<String, Object> output,
            @ToolArg(description = DEVICE, required = false) String device, @ToolArg(description = PROFILE, required = false) String profile) {
        return answer(agent -> editor.setOutput(device, profile, control, object(output)));
    }

    @Tool(name = "set_conditions", description = "Changes what a light, display, ring or meter shows when: a list of lines, of which the top one that is so shows, else what set_output or set_lighting gives. "
                                                + "This is the way to show something else while muted, in a bank, while an app is in front, on a notification, ...: a line for each case, with a simple text or color. "
                                                + "The lines take the place of the whole list, so give those of get_profile again to keep them. Answers how each condition stands now (describe_settings conditions).")
    ToolResponse setConditions(@ToolArg(description = "The control's id from get_overview, or on a PCPanel a light's name such as knob0 or logo") String control,
            @ToolArg(description = "The lines, top one first, such as {\"trigger\": \"CONDITION\", \"condition\": \"audio.target.muted\", \"text\": \"Muted\"}; an empty list removes them all") List<Map<String, Object>> lines,
            @ToolArg(description = "Whether these are the lines that count on every profile of the device; without it those of the profile. They come before the profile's own", required = false) Boolean everyProfile,
            @ToolArg(description = "How a colored light shows several lines that are so", required = false) Map<String, Object> show,
            @ToolArg(description = DEVICE, required = false) String device, @ToolArg(description = PROFILE, required = false) String profile) {
        return answer(agent -> editor.setConditions(device, profile, control, lines.stream().map(this::object).toList(), Boolean.TRUE.equals(everyProfile), show == null ? null : object(show)));
    }

    @Tool(name = "get_lighting", annotations = @Tool.Annotations(readOnlyHint = true, destructiveHint = false),
            description = "A profile's lights, in the form set_lighting takes.")
    ToolResponse getLighting(@ToolArg(description = DEVICE, required = false) String device,
            @ToolArg(description = PROFILE, required = false) String profile) {
        return answer(agent -> lighting.show(editor.catalog(), places.find(device, profile)));
    }

    @Tool(name = "set_lighting", description = "Changes a profile's lights (describe_settings lighting); what you don't name stays as it is. "
                                              + "With lights each light gets its own setting (lightingMode CUSTOM), and one never set is off.")
    ToolResponse setLighting(@ToolArg(description = "The settings to change") Map<String, Object> lighting,
            @ToolArg(description = DEVICE, required = false) String device, @ToolArg(description = PROFILE, required = false) String profile) {
        return answer(agent -> editor.setLighting(device, profile, object(lighting)));
    }

    @Tool(name = "get_settings", annotations = @Tool.Annotations(readOnlyHint = true, destructiveHint = false),
            description = "The settings of PCPanel itself, for every device and profile: the overlay (the on-screen volume display), how controls and volumes behave, and more. onlyTheUser is what you can't see or change.")
    ToolResponse getSettings() {
        return answer(agent -> mapper.createObjectNode().<ObjectNode>set("settings", editor.text().show(settings.now(editor.catalog())))
                                     .set("onlyTheUser", mapper.valueToTree(AgentSettings.onlyTheUser())));
    }

    @Tool(name = "set_settings", description = "Changes settings of PCPanel itself (describe_settings appSettings), such as the overlay's look; what you don't name stays as it is. Null puts a setting back to its default. "
                                              + "For the overlay's look, try it with show_overlay first.")
    ToolResponse setSettings(@ToolArg(description = "The settings to change") Map<String, Object> settings) {
        return answer(agent -> editor.setSettings(agent, object(settings)));
    }

    @Tool(name = "show_overlay", annotations = @Tool.Annotations(readOnlyHint = true, destructiveHint = false),
            description = "A picture of the overlay with an example in it, at twice its size, on a dark and on a light background. With settings it shows how it would look with those, without changing anything.")
    ToolResponse showOverlay(@ToolArg(description = "The overlay settings to try, as in set_settings", required = false) Map<String, Object> settings) {
        return answer(agent -> ToolResponse.success(
                new ImageContent(Base64.getEncoder().encodeToString(this.settings.overlay(editor.catalog(), object(settings))), "image/png")));
    }

    @Tool(name = "save_curve", description = "Adds a response curve to the library, or changes the one with this id for every control using it. list_choices curves gives them.")
    ToolResponse saveCurve(@ToolArg(description = "Letters, digits, - and _") String id,
            @ToolArg(description = "What the user sees") String name,
            @ToolArg(description = "-100 to 100: 0 is straight, 50 logarithmic. Not with points", required = false) Integer amount,
            @ToolArg(description = "A curve through points instead: a list of {x, y} from 0 to 1, x going up", required = false) List<Map<String, Object>> points) {
        return answer(agent -> {
            if (points == null && amount == null) {
                throw new AgentException("Give an amount or points");
            }
            var curve = mapper.createObjectNode().put("id", id).put("name", name).put("mode", points == null ? "amount" : "points").put("amount", amount == null ? 0 : amount);
            curve.set("points", mapper.valueToTree(points));
            try {
                return editor.saveCurve(mapper.treeToValue(curve, CurveDefinition.class));
            } catch (JacksonException e) {
                throw new AgentException("A point is {\"x\": 0.5, \"y\": 0.5}");
            }
        });
    }

    @Tool(name = "delete_curve", description = "Removes a response curve from the library. Controls using it then run straight.")
    ToolResponse deleteCurve(@ToolArg(description = "The curve's id") String id) {
        return answer(agent -> editor.deleteCurve(id));
    }

    // ── Profiles and banks ────────────────────────────────────────────────────

    @Tool(name = "create_profile", annotations = @Tool.Annotations(destructiveHint = false), description = "Makes a new profile, empty or as a copy of another one.")
    ToolResponse createProfile(@ToolArg(description = "The new profile's name") String name,
            @ToolArg(description = "The profile to copy; without it the new one is empty", required = false) String copyOf,
            @ToolArg(description = DEVICE, required = false) String device) {
        return answer(agent -> editor.createProfile(device, name, copyOf));
    }

    @Tool(name = "rename_profile", description = "Renames a profile, also in the actions that switch to it.")
    ToolResponse renameProfile(@ToolArg(description = "The profile") String profile, @ToolArg(description = "Its new name") String name,
            @ToolArg(description = DEVICE, required = false) String device) {
        return answer(agent -> editor.renameProfile(device, profile, name));
    }

    @Tool(name = "delete_profile", description = "Deletes a profile with everything in it. The one in use can't be deleted.")
    ToolResponse deleteProfile(@ToolArg(description = "The profile") String profile, @ToolArg(description = DEVICE, required = false) String device) {
        return answer(agent -> editor.deleteProfile(device, profile));
    }

    @Tool(name = "switch_profile", annotations = @Tool.Annotations(destructiveHint = false), description = "Puts another profile in use on the device.")
    ToolResponse switchProfile(@ToolArg(description = "The profile") String profile, @ToolArg(description = DEVICE, required = false) String device) {
        return answer(agent -> editor.switchProfile(device, profile));
    }

    @Tool(name = "order_profiles", annotations = @Tool.Annotations(destructiveHint = false), description = "Changes the order of a device's profiles.")
    ToolResponse orderProfiles(@ToolArg(description = "The profiles' names in their new order") List<String> order,
            @ToolArg(description = DEVICE, required = false) String device) {
        return answer(agent -> editor.orderProfiles(device, order));
    }

    @Tool(name = "set_profile_settings", description = "Changes when a profile is used. What you leave out stays as it is.")
    ToolResponse setProfileSettings(@ToolArg(description = PROFILE, required = false) String profile,
            @ToolArg(description = "Whether this is the main profile, which the device starts with", required = false) Boolean main,
            @ToolArg(description = "Whether this is the base layer: what a control does when a profile leaves it empty", required = false) Boolean baseLayer,
            @ToolArg(description = "Apps that switch to this profile when they come to the front, as in list_choices apps", required = false) List<String> activateApplications,
            @ToolArg(description = "Whether it goes back to the main profile when that app loses the focus", required = false) Boolean focusBackOnLost,
            @ToolArg(description = DEVICE, required = false) String device) {
        return answer(agent -> editor.setProfileSettings(device, profile, main, baseLayer, activateApplications, focusBackOnLost));
    }

    @Tool(name = "add_bank", annotations = @Tool.Annotations(destructiveHint = false),
            description = "Gives a control a further set of actions, a bank. Banks with one name on several controls switch together, by a 'Select bank' action. "
                          + "While a bank runs that a control doesn't have, that control does its first bank; one with no banks always does the same. An empty bank does nothing. get_guidelines has more under Banks.")
    ToolResponse addBank(@ToolArg(description = CONTROL) String control, @ToolArg(description = "The bank's name") String bank,
            @ToolArg(description = "The name of the bank the control's own actions are for, when it has no banks yet; needed when the profile has banks", required = false) String firstBank,
            @ToolArg(description = DEVICE, required = false) String device, @ToolArg(description = PROFILE, required = false) String profile) {
        return answer(agent -> editor.addBank(device, profile, control, bank, firstBank));
    }

    @Tool(name = "remove_bank", description = "Removes a bank and its actions from a control.")
    ToolResponse removeBank(@ToolArg(description = CONTROL) String control, @ToolArg(description = "The bank's name") String bank,
            @ToolArg(description = DEVICE, required = false) String device, @ToolArg(description = PROFILE, required = false) String profile) {
        return answer(agent -> editor.removeBank(device, profile, control, bank));
    }

    @Tool(name = "rename_bank", description = "Renames a bank on every control of the profile.")
    ToolResponse renameBank(@ToolArg(description = "The bank's name") String bank, @ToolArg(description = "Its new name") String name,
            @ToolArg(description = DEVICE, required = false) String device, @ToolArg(description = PROFILE, required = false) String profile) {
        return answer(agent -> editor.renameBank(device, profile, bank, name));
    }

    @Tool(name = "order_banks", annotations = @Tool.Annotations(destructiveHint = false),
            description = "Changes the order of a profile's banks. A control's first bank in that order becomes its own actions.")
    ToolResponse orderBanks(@ToolArg(description = "The banks' names in their new order") List<String> order,
            @ToolArg(description = DEVICE, required = false) String device, @ToolArg(description = PROFILE, required = false) String profile) {
        return answer(agent -> editor.orderBanks(device, profile, order));
    }

    @Tool(name = "export_setup", annotations = @Tool.Annotations(readOnlyHint = true, destructiveHint = false),
            description = "A profile as a setup, to put on another device of the same kind or in another PCPanel with import_setup. Passwords, keys and the text an action types or copies are left out, "
                          + "and such an action's 'hidden' names the fields that lack something; import_setup adds it without them, for the user to fill in. review names what runs things.")
    ToolResponse exportSetup(@ToolArg(description = PROFILE, required = false) String profile, @ToolArg(description = DEVICE, required = false) String device) {
        return answer(agent -> {
            var place = places.find(device, profile);
            var name = place.profile().getName();
            var export = setups.exportForAgent(place.serial(), new SetupExportRequest(name, name, null, null, true, true));
            try {
                var result = mapper.createObjectNode();
                result.set("setup", mapper.readTree(export.json()));
                result.set("review", mapper.valueToTree(export.review()));
                return result;
            } catch (JacksonException e) {
                throw new IllegalStateException(e);
            }
        });
    }

    @Tool(name = "import_setup", annotations = @Tool.Annotations(destructiveHint = false),
            description = "Adds a setup from export_setup to a device as a new profile. One with actions that run things on the PC waits until the user agrees in PCPanel.")
    ToolResponse importSetup(@ToolArg(description = "The setup, whole") Map<String, Object> setup, @ToolArg(description = DEVICE, required = false) String device) {
        return answer(agent -> editor.importSetup(agent, device, object(setup)));
    }

    // ── MIDI devices and templates ────────────────────────────────────────────

    @Tool(name = "get_midi", annotations = @Tool.Annotations(readOnlyHint = true, destructiveHint = false),
            description = "The MIDI devices plugged in or added, and the templates: a template describes a MIDI device's controls, what they send and show, and how they are laid out.")
    ToolResponse midi() {
        return answer(agent -> midi.overview());
    }

    @Tool(name = "describe_midi_template", annotations = @Tool.Annotations(readOnlyHint = true, destructiveHint = false),
            description = "What a MIDI template is made of: its fields, kinds of controls, messages and outputs. Read it before making or changing one.")
    ToolResponse describeMidiTemplate() {
        return answer(agent -> ToolResponse.success(AgentMidi.guide()));
    }

    @Tool(name = "get_midi_template", annotations = @Tool.Annotations(readOnlyHint = true, destructiveHint = false),
            description = "A MIDI template, in the form create_midi_template and change_midi_template take. One that comes with PCPanel is a good example.")
    ToolResponse midiTemplate(@ToolArg(description = TEMPLATE) String template) {
        return answer(agent -> midi.show(template));
    }

    @Tool(name = "show_midi_template", annotations = @Tool.Annotations(readOnlyHint = true, destructiveHint = false),
            description = "A picture of a MIDI template as the user sees it, to check its layout.")
    ToolResponse showMidiTemplate(@ToolArg(description = TEMPLATE) String template,
            @ToolArg(description = "Write each control's id on it", required = false) Boolean ids,
            @ToolArg(description = "For a device that switches its controls to a second function: the one to show; without it normal", required = false) String function) {
        return answer(agent -> ToolResponse.success(
                new ImageContent(Base64.getEncoder().encodeToString(midi.picture(template, function, Boolean.TRUE.equals(ids))), "image/png")));
    }

    @Tool(name = "create_midi_template", annotations = @Tool.Annotations(destructiveHint = false),
            description = "Makes a MIDI template of the user's own, new or as a copy of another one. use_midi_template then puts a device on it.")
    ToolResponse createMidiTemplate(@ToolArg(description = "What the user sees, such as the device's name") String name,
            @ToolArg(description = "The id of the template to copy", required = false) String copyOf,
            @ToolArg(description = "Its fields from describe_midi_template; with copyOf only what differs, as in change_midi_template", required = false) Map<String, Object> template) {
        return answer(agent -> midi.create(name, copyOf, object(template)));
    }

    @Tool(name = "change_midi_template", description = "Changes a MIDI template of the user's own; devices running it follow at once. What you don't name stays, null removes a field.")
    ToolResponse changeMidiTemplate(@ToolArg(description = TEMPLATE) String template,
            @ToolArg(description = "The fields to change. In controls only the controls to add or change, each with its id and the fields that change; another list, such as outputs or decorations, is replaced whole", required = false) Map<String, Object> changes,
            @ToolArg(description = "The ids of controls to remove", required = false) List<String> remove,
            @ToolArg(description = "Controls to give another id, as {\"old\": \"new\"}; they keep their actions. changes uses the new ids", required = false) Map<String, String> rename) {
        return answer(agent -> midi.change(template, object(changes), remove, rename));
    }

    @Tool(name = "delete_midi_template", description = "Deletes a MIDI template of the user's own that no device runs.")
    ToolResponse deleteMidiTemplate(@ToolArg(description = TEMPLATE) String template) {
        return answer(agent -> midi.delete(template));
    }

    @Tool(name = "use_midi_template", description = "Puts a MIDI device on a template, and adds the device to PCPanel when it wasn't. Actions stay with controls that have the same id in both templates.")
    ToolResponse useMidiTemplate(@ToolArg(description = MIDI_DEVICE) String device, @ToolArg(description = TEMPLATE) String template) {
        return answer(agent -> midi.use(device, template));
    }

    @Tool(name = "learn_midi", annotations = @Tool.Annotations(readOnlyHint = true, destructiveHint = false),
            description = "Listens to a MIDI device while the user uses its controls, and gives for each what it sent and the kind and input it most likely has. "
                          + "First tell the user which controls to move or press, and in which order. It answers a few seconds after the last one. Meanwhile the device runs no actions.")
    ToolResponse learnMidi(@ToolArg(description = MIDI_DEVICE) String device,
            @ToolArg(description = "How long to listen at most, 1 to 45 seconds; without it 20", required = false) Integer seconds) {
        return answer(agent -> midi.learn(device, seconds));
    }

    @Tool(name = "test_midi_output", annotations = @Tool.Annotations(destructiveHint = false),
            description = "Shows a sample on a control of a connected MIDI device for a second or two, to find out whether its outputs are right: a level, a light or a text.")
    ToolResponse testMidiOutput(@ToolArg(description = MIDI_DEVICE) String device,
            @ToolArg(description = "The control's id in the device's template") String control) {
        return answer(agent -> mapper.createObjectNode().put("result", midi.test(device, control)));
    }

    // ── Undo and requests ─────────────────────────────────────────────────────

    @Tool(name = "undo_last_change", description = "Takes back the last change made here, if the user changed nothing since. Can be repeated.")
    ToolResponse undo() {
        return answer(agent -> editor.undo());
    }

    @Tool(name = "get_request", annotations = @Tool.Annotations(readOnlyHint = true, destructiveHint = false),
            description = "How something the user had to agree to went: waiting, running, done, refused or failed. With waitSeconds it answers as soon as the user did, so you need not ask again and again.")
    ToolResponse request(@ToolArg(description = "The request from the answer to your change") String request,
            @ToolArg(description = "How long to wait for the user at most, 0 to " + MAX_WAIT + " seconds; without it not at all", required = false) Integer waitSeconds) {
        return answer(agent -> {
            var seconds = waitSeconds == null ? 0 : Math.clamp(waitSeconds, 0, MAX_WAIT);
            var outcome = requests.await(door.agentId(), request, seconds * 1_000L);
            if (outcome == null) {
                throw new AgentException("There is no such request (any more)");
            }
            return mapper.createObjectNode().put("state", outcome.state()).put("message", outcome.message());
        });
    }

    private ObjectNode object(@Nullable Map<String, Object> value) {
        return value == null ? mapper.createObjectNode() : mapper.valueToTree(value);
    }

    private ToolResponse answer(Function<String, Object> work) {
        try {
            var result = work.apply(door.agent());
            if (result instanceof ToolResponse response) {
                return response;
            }
            JsonNode json = result instanceof AgentEditor.Change change ? changed(change) : mapper.valueToTree(result);
            return ToolResponse.success(mapper.writeValueAsString(json));
        } catch (AgentException e) {
            return ToolResponse.error(e.getMessage());
        } catch (WebApplicationException e) {
            log.warn("A change an agent asked for was refused", e);
            return ToolResponse.error("PCPanel refused this: " + e.getMessage());
        } catch (RuntimeException e) {
            log.error("A tool of an agent failed", e);
            return ToolResponse.error("Something went wrong in PCPanel");
        }
    }

    private ObjectNode changed(AgentEditor.Change change) {
        var result = mapper.createObjectNode().put("result", change.result());
        return change.request() == null ? result : result.put("request", change.request());
    }
}
