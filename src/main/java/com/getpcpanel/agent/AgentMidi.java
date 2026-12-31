package com.getpcpanel.agent;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;

import javax.annotation.Nullable;

import org.apache.commons.lang3.StringUtils;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.getpcpanel.agent.AgentEditor.Change;
import com.getpcpanel.device.provider.DeviceProviderRegistry;
import com.getpcpanel.device.provider.midi.MidiLearnService;
import com.getpcpanel.device.provider.midi.MidiProvider;
import com.getpcpanel.device.provider.midi.template.MidiTemplate;
import com.getpcpanel.device.provider.midi.template.MidiTemplateCodec;
import com.getpcpanel.device.provider.midi.template.MidiTemplate.Layout;
import com.getpcpanel.device.provider.midi.template.MidiTemplate.TemplateControl;
import com.getpcpanel.device.provider.midi.template.MidiTemplateRegistry;
import com.getpcpanel.device.provider.midi.template.TemplatePicture;
import com.getpcpanel.device.rest.MidiResource;
import com.getpcpanel.rest.model.dto.AddMidiDeviceDto;
import com.getpcpanel.rest.model.dto.LearnedSourceDto;
import com.getpcpanel.rest.model.dto.MidiDeviceDto;
import com.getpcpanel.rest.model.dto.SetMidiTemplateDto;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.ws.rs.core.Response;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DatabindException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.exc.UnrecognizedPropertyException;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * MIDI devices and their templates for an agent: reading, making and changing templates through the UI's own methods,
 * learning what a device sends, and trying what it shows. A template that comes with PCPanel is only copied. The pictures
 * and starter setups in a template are named, not given: a picture is far too long to read, and setups are made by sharing.
 */
@ApplicationScoped
public class AgentMidi {
    private static final String GUIDE = "/agent/midi-template.md";
    private static final String CONTROLS = "controls";
    private static final String PICTURE = "picture:";
    private static final Pattern CONTROL_ID = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._-]{0,63}");
    private static final int MAX_CONTROLS = 300;
    private static final int MAX_LEARN_SECONDS = 45;
    /** How long a device is quiet before what it sent is answered. */
    private static final int QUIET_SECONDS = 4;
    private static final long POLL_MILLIS = 250;

    /** Refuses a field that doesn't exist, so a misspelled one is told rather than lost. */
    private static final ObjectMapper STRICT = JsonMapper.builderWithJackson2Defaults()
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .changeDefaultPropertyInclusion(i -> i.withValueInclusion(JsonInclude.Include.NON_NULL).withContentInclusion(JsonInclude.Include.NON_NULL))
            .build();

    @Inject AgentEditor editor;
    @Inject MidiResource resource;
    @Inject MidiTemplateRegistry templates;
    @Inject MidiLearnService learning;
    @Inject DeviceProviderRegistry providers;

    // ── Reading ───────────────────────────────────────────────────────────────

    /** The MIDI devices plugged in or added before, and the templates there are. */
    ObjectNode overview() {
        var result = STRICT.createObjectNode();
        var devices = result.putArray("devices");
        var statuses = resource.statuses();
        var seen = new HashSet<String>();
        for (var d : resource.listDevices()) {
            seen.add(d.id());
            var node = devices.addObject().put("device", d.id()).put("name", d.name()).put("pluggedIn", true)
                              .put("added", statuses.containsKey(d.id())).put("inUse", d.connected());
            if (d.problem() != null) {
                node.put("problem", d.problem());
            }
            if (d.templateId() != null) {
                node.put("template", d.templateId());
            } else {
                node.set("templatesForIt", STRICT.valueToTree(d.suggestions().stream().map(s -> s.id()).toList()));
            }
        }
        statuses.forEach((id, status) -> {
            if (!seen.contains(id)) {
                devices.addObject().put("device", id).put("pluggedIn", false).put("added", true).put("template", status.templateId());
            }
        });
        var list = result.putArray("templates");
        for (var t : resource.listTemplates()) {
            var node = list.addObject().put("template", t.id()).put("name", t.name()).put("comesWithPCPanel", t.builtIn());
            node.set("usedBy", STRICT.valueToTree(resource.devicesUsing(t.id())));
        }
        return result;
    }

    /** The MIDI devices that are plugged in but not added to PCPanel, by id. */
    List<String> notAdded() {
        var added = resource.statuses().keySet();
        return resource.listDevices().stream().map(d -> d.id()).filter(id -> !added.contains(id)).toList();
    }

    /** How much text a control of a device shows, in words; null for one that shows no text. */
    @Nullable
    String textSize(String device, String control) {
        var status = resource.statuses().get(device);
        var template = status == null || status.templateId() == null ? null : templates.find(status.templateId()).orElse(null);
        return template == null ? null : template.controls().stream().filter(c -> c.id().equals(control)).findFirst().map(AgentMidi::textSize).orElse(null);
    }

    @Nullable
    static String textSize(TemplateControl control) {
        var lines = MidiTemplateCodec.textLines(control);
        if (lines == null) {
            return null;
        }
        var columns = MidiTemplateCodec.textColumns(control);
        return lines + (lines == 1 ? " line" : " lines") + (columns == 0 ? "" : " of " + columns + " characters");
    }

    /** What a template is made of, as text. */
    static String guide() {
        try (InputStream in = AgentMidi.class.getResourceAsStream(GUIDE)) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8).replace("<icons>", String.join(", ", TemplatePicture.icons()));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    ObjectNode show(String id) {
        return tree(find(id));
    }

    byte[] picture(String id, @Nullable String function, boolean ids) {
        var template = find(id);
        var shown = StringUtils.defaultIfBlank(function, TemplateControl.NORMAL);
        must(TemplateControl.NORMAL.equals(shown) || template.functions().contains(shown),
                "This template has no function '" + shown + "'; it has " + TemplateControl.NORMAL + " " + String.join(" ", template.functions()));
        return TemplatePicture.png(template, shown, ids);
    }

    private MidiTemplate find(String id) {
        return templates.find(id).orElseThrow(() -> new AgentException("There is no template '" + id + "'; get_midi gives them"));
    }

    /** A template as an agent sees and sends it: with each picture by name. */
    private static ObjectNode tree(MidiTemplate template) {
        ObjectNode tree = STRICT.valueToTree(template);
        tree.remove("setups");
        tree.remove("formatVersion");
        for (var decoration : tree.path("layout").path("decorations")) {
            if (decoration.has("image")) {
                ((ObjectNode) decoration).put("image", pictureName(template.id(), decoration.path("image").asString("")));
            }
        }
        return tree;
    }

    private static String pictureName(String template, String image) {
        return PICTURE + template + ":" + UUID.nameUUIDFromBytes(image.getBytes(StandardCharsets.UTF_8));
    }

    // ── Templates ─────────────────────────────────────────────────────────────

    /** A new template, empty or a copy of {@code copyOf}, with {@code changes} made to it. */
    Change create(String name, @Nullable String copyOf, ObjectNode changes) {
        must(StringUtils.isNotBlank(name) && name.length() <= 100, "A template's name has 1 to 100 characters");
        var from = StringUtils.isBlank(copyOf) ? null : find(copyOf);
        var id = UUID.randomUUID().toString();
        var base = from == null
                ? new MidiTemplate(MidiTemplate.FORMAT_VERSION, id, name.strip(), null, null, null, List.of(), new Layout(200, 113), null)
                : new MidiTemplate(from.formatVersion(), id, name.strip(), from.author(), from.description(), from.match(), from.controls(), from.layout(),
                        from.setups(), from.mackieStrip());
        var next = changed(base, changes, List.of(), Map.of());
        return editor.changing(() -> {
            save(next, Map.of());
            return "Made template '" + next.name() + "' with id " + id + "; use_midi_template puts a device on it";
        }, new AgentEditor.Outside() {
            @Override
            public void check() {
                unchanged(id, next);
                must(resource.devicesUsing(id).isEmpty(), "A device runs this template now");
            }

            @Override
            public void undo() {
                templates.deleteUser(id);
            }

            @Override
            public void undone() {
                // no device runs it
            }
        });
    }

    /** Changes a template; every device running it goes on with the changed one, its actions stay with the controls. */
    Change change(String id, ObjectNode changes, @Nullable List<String> remove, @Nullable Map<String, String> rename) {
        var before = find(id);
        must(!builtIn(id), "This template comes with PCPanel and stays as it is; make a copy of it with create_midi_template and change that");
        var renames = rename == null ? Map.<String, String>of() : rename;
        var next = changed(before, changes, remove == null ? List.of() : remove, renames);
        return editor.changing(() -> {
            unchanged(id, before);
            save(next, renames);
            var users = resource.devicesUsing(id);
            return "Changed template '" + next.name() + "'" + (users.isEmpty() ? "" : ", which " + String.join(", ", users) + " runs");
        }, new AgentEditor.Outside() {
            @Override
            public void check() {
                unchanged(id, next);
            }

            @Override
            public void undo() {
                templates.saveUser(before);
            }

            @Override
            public void undone() {
                providers.find(MidiProvider.PROVIDER_ID, MidiProvider.class).ifPresent(MidiProvider::templatesChanged);
            }
        });
    }

    Change delete(String id) {
        var before = find(id);
        must(!builtIn(id), "This template comes with PCPanel and can't be deleted");
        var users = resource.devicesUsing(id);
        must(users.isEmpty(), String.join(", ", users) + " runs this template; give it another one first");
        return editor.changing(() -> {
            resource.deleteTemplate(id);
            return "Deleted template '" + before.name() + "'";
        }, new AgentEditor.Outside() {
            @Override
            public void check() {
                must(templates.find(id).isEmpty(), "There is a template with this id again");
            }

            @Override
            public void undo() {
                templates.saveUser(before);
            }

            @Override
            public void undone() {
                providers.find(MidiProvider.PROVIDER_ID, MidiProvider.class).ifPresent(MidiProvider::templatesChanged);
            }
        });
    }

    /** Puts a device on a template, adding the device to PCPanel first when it wasn't. */
    Change use(String device, String template) {
        var name = find(template).name();
        var added = resource.statuses().containsKey(device);
        must(added || resource.listDevices().stream().anyMatch(d -> d.id().equals(device)), "There is no MIDI device '" + device + "'; get_midi gives them");
        return editor.changing(() -> {
            ok(added ? resource.setTemplate(device, new SetMidiTemplateDto(template)) : resource.addDevice(device, new AddMidiDeviceDto(template)));
            var problem = resource.listDevices().stream().filter(d -> d.id().equals(device)).map(MidiDeviceDto::problem).filter(p -> p != null).findFirst();
            return (added ? "The device now runs '" : "Added the device; it runs '") + name + "'" + problem.map(p -> ", but it did not open: " + p).orElse("");
        });
    }

    private boolean builtIn(String id) {
        return templates.info(id).filter(MidiTemplateRegistry.TemplateInfo::builtIn).isPresent();
    }

    private void unchanged(String id, MidiTemplate expected) {
        must(expected.equals(templates.find(id).orElse(null)), "This template changed meanwhile, so nothing was done; read it again");
    }

    private void save(MidiTemplate template, Map<String, String> renames) {
        ok(resource.saveTemplate(renames.entrySet().stream().map(e -> e.getKey() + ":" + e.getValue()).toList(), template.write()));
    }

    private MidiTemplate changed(MidiTemplate template, ObjectNode changes, List<String> remove, Map<String, String> renames) {
        for (var fixed : List.of("id", "setups", "formatVersion")) {
            must(!changes.has(fixed), "A template's " + fixed + " can't be set");
        }
        var tree = (ObjectNode) STRICT.valueToTree(template);
        var ids = new ArrayList<String>();
        tree.path(CONTROLS).forEach(c -> ids.add(c.path("id").asString("")));
        rename(tree, ids, renames);
        remove.forEach(id -> must(ids.contains(renames.getOrDefault(id, id)), "There is no control '" + id + "' to remove"));
        var gone = remove.stream().map(id -> renames.getOrDefault(id, id)).toList();
        var controls = tree.withArray(CONTROLS);
        for (var i = controls.size() - 1; i >= 0; i--) {
            if (gone.contains(controls.get(i).path("id").asString(""))) {
                controls.remove(i);
            }
        }
        var rest = changes.deepCopy();
        var sent = rest.remove(CONTROLS);
        merge(tree, rest);
        if (sent != null) {
            must(sent.isArray(), "controls is a list of controls");
            sent.forEach(control -> put(controls, control));
        }
        must(controls.size() <= MAX_CONTROLS, "A template has at most " + MAX_CONTROLS + " controls");
        for (var decoration : tree.path("layout").path("decorations")) {
            var image = decoration.path("image").asString("");
            if (image.startsWith(PICTURE)) {
                ((ObjectNode) decoration).put("image", picture(image));
            }
        }
        var next = read(tree);
        next.controls().forEach(c -> must(c.icon() == null || TemplatePicture.hasIcon(c.icon()) || template.controls().stream().anyMatch(o -> c.icon().equals(o.icon())),
                "There is no icon '" + c.icon() + "' for " + c.id() + "; describe_midi_template names them"));
        return next;
    }

    /** Gives controls another id, also where others name them. All at once, so two can swap. */
    private static void rename(ObjectNode tree, List<String> ids, Map<String, String> renames) {
        renames.forEach((from, to) -> {
            must(ids.contains(from), "There is no control '" + from + "' to rename");
            must(!ids.contains(to) || renames.containsKey(to), "There is a control '" + to + "' already");
        });
        must(new HashSet<>(renames.values()).size() == renames.size(), "Two controls can't get one id");
        for (var control : tree.path(CONTROLS)) {
            for (var field : List.of("id", "follows", "switchesTo", "worksIn")) {
                var now = control.path(field).asString(null);
                if (now != null && renames.containsKey(now)) {
                    ((ObjectNode) control).put(field, renames.get(now));
                }
            }
        }
        ids.replaceAll(id -> renames.getOrDefault(id, id));
        ids.forEach(id -> must(!renames.containsValue(id) || CONTROL_ID.matcher(id).matches(), "'" + id + "' can't be an id: letters, digits, '.', '_' and '-'"));
    }

    /** Changes the control of the same id, or adds a new one. */
    private static void put(ArrayNode controls, JsonNode sent) {
        var id = sent.path("id").asString("");
        must(CONTROL_ID.matcher(id).matches(), "Each control needs an id of letters, digits, '.', '_' and '-'");
        ObjectNode control = null;
        for (var there : controls) {
            if (id.equals(there.path("id").asString(""))) {
                control = (ObjectNode) there;
            }
        }
        if (control == null) {
            control = controls.addObject();
        }
        merge(control, (ObjectNode) sent);
        for (var message : List.of("input", "push")) {
            var binding = control.path(message);
            if (binding.isObject()) {
                must(binding.hasNonNull("type") && (binding.hasNonNull("number") || "pitchBend".equals(binding.path("type").asString(""))),
                        "The " + message + " of '" + id + "' needs a type and a number");
            }
        }
    }

    /** A JSON merge patch (RFC 7386): what is named changes, null removes a field, a list is replaced whole. */
    private static void merge(ObjectNode target, ObjectNode patch) {
        patch.properties().forEach(e -> {
            var value = e.getValue();
            if (value.isNull()) {
                target.remove(e.getKey());
            } else if (value instanceof ObjectNode object) {
                merge(target.get(e.getKey()) instanceof ObjectNode there ? there : target.putObject(e.getKey()), object);
            } else {
                target.set(e.getKey(), value);
            }
        });
    }

    /** The picture a name from {@code pictureName} stands for, from whichever template it is in. */
    private String picture(String name) {
        for (var template : templates.all()) {
            for (var decoration : template.layout().decorations()) {
                if (decoration.image() != null && pictureName(template.id(), decoration.image()).equals(name)) {
                    return decoration.image();
                }
            }
        }
        throw new AgentException("There is no " + name + " (any more)");
    }

    private static MidiTemplate read(ObjectNode tree) {
        try {
            return STRICT.treeToValue(tree, MidiTemplate.class);
        } catch (UnrecognizedPropertyException e) {
            throw new AgentException("There is no field " + path(e) + "; there are " + e.getKnownPropertyIds().stream().map(String::valueOf).sorted().toList());
        } catch (DatabindException e) {
            throw new AgentException(path(e) + " isn't right: " + StringUtils.substringBefore(e.getOriginalMessage(), "\n"));
        } catch (JacksonException e) {
            throw new AgentException("PCPanel can't read this: " + e.getOriginalMessage());
        }
    }

    private static String path(DatabindException e) {
        var result = new StringBuilder();
        e.getPath().forEach(p -> result.append(p.getPropertyName() == null ? "[" + p.getIndex() + "]" : (result.isEmpty() ? "" : ".") + p.getPropertyName()));
        return result.toString();
    }

    // ── The device itself ─────────────────────────────────────────────────────

    /**
     * What the device sends within {@code seconds} while the user uses its controls, answered once it is quiet after
     * something came. Meanwhile it runs no actions.
     */
    List<LearnedSourceDto> learn(String device, @Nullable Integer seconds) {
        must(!learning.isLearning(device), "PCPanel is learning from this device already, in its template editor or for another agent");
        must(learning.start(device), "There is no MIDI device '" + device + "' to listen to now; get_midi gives them");
        var heard = new HashMap<String, Integer>();
        try {
            var now = System.nanoTime();
            var end = now + Math.clamp(seconds == null ? 20 : seconds, 1, MAX_LEARN_SECONDS) * 1_000_000_000L;
            var last = now;
            while (now < end && (heard.isEmpty() || now - last < QUIET_SECONDS * 1_000_000_000L)) {
                Thread.sleep(POLL_MILLIS);
                now = System.nanoTime();
                for (var source : learning.poll(device).orElseThrow(() -> new AgentException("Something else started learning from this device"))) {
                    if (!Integer.valueOf(source.count()).equals(heard.put(source.key(), source.count()))) {
                        last = now;
                    }
                }
            }
            return learning.poll(device).orElse(List.of());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AgentException("Learning was stopped");
        } finally {
            learning.stop(device);
        }
    }

    /** Shows a sample on a control of a device: a level, a light, a text, as its template describes them. */
    String test(String device, String control) {
        var status = resource.statuses().get(device);
        must(status != null && status.templateId() != null, "This is no MIDI device with a template; get_midi gives them");
        var template = find(status.templateId());
        var tested = template.controls().stream().filter(c -> c.id().equals(control)).findFirst()
                             .orElseThrow(() -> new AgentException("There is no control '" + control + "' in the device's template"));
        must(!tested.outputs().isEmpty(), "This control has no outputs, so it shows nothing");
        must(resource.listDevices().stream().anyMatch(d -> d.id().equals(device) && d.connected()), "This device isn't connected now");
        var response = resource.testOutput(device, control, template.write());
        must(response.getStatus() != Response.Status.CONFLICT.getStatusCode(), "This device can't receive anything, so it shows nothing");
        ok(response);
        return "Sent. A level goes to 25 % and then 75 %, a light on and then off, a display shows 'PCPanel'; ask the user what the device did";
    }

    private static void ok(Response response) {
        if (response.getStatus() >= 400) {
            throw new AgentException(response.getEntity() instanceof String problem ? problem : "PCPanel refused this");
        }
    }

    private static void must(boolean right, String otherwise) {
        if (!right) {
            throw new AgentException(otherwise);
        }
    }
}
