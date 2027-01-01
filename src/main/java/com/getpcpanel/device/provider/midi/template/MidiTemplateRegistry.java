package com.getpcpanel.device.provider.midi.template;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

import javax.annotation.Nullable;

import com.getpcpanel.util.io.PcPanelRoot;

import org.apache.commons.lang3.StringUtils;

import jakarta.enterprise.context.ApplicationScoped;
import lombok.extern.log4j.Log4j2;
import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/**
 * The MIDI templates the app knows: built-in ones shipped as resources (listed in {@code index.json}, since a native
 * image cannot list a resource directory) and the user's own in {@code ${pcpanel.root}/midi-templates/}. A user template
 * with a built-in's id takes its place. A file that cannot be read or fails validation is skipped with a warning naming
 * it and its problems.
 */
@Log4j2
@ApplicationScoped
public class MidiTemplateRegistry {
    private static final Pattern SAFE_ID = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._-]{0,99}");

    private final String resourceDir;
    private final Path userDir;
    @Nullable private Map<String, Entry> templates;

    /** A template's summary for lists; {@code builtIn} is false for the user's own (also when it replaces a built-in). */
    public record TemplateInfo(String id, String name, @Nullable String author, boolean builtIn, boolean forScreen) {
    }

    private record Entry(MidiTemplate template, boolean builtIn, @Nullable Path file) {
    }

    public MidiTemplateRegistry() {
        this("midi-templates", dataDir().resolve("midi-templates"));
    }

    /** The app's data folder: {@code pcpanel.root} as configured (the dev profile has its own), else as resolved for this OS. */
    private static Path dataDir() {
        try {
            var configured = org.eclipse.microprofile.config.ConfigProvider.getConfig().getOptionalValue("pcpanel.root", String.class);
            if (configured.isPresent() && !configured.get().isBlank()) {
                return Path.of(configured.get());
            }
        } catch (IllegalStateException e) {
            // no config (a plain test): the resolved folder
        }
        return PcPanelRoot.resolve();
    }

    public MidiTemplateRegistry(String resourceDir, Path userDir) {
        this.resourceDir = resourceDir;
        this.userDir = userDir;
    }

    /** The loaded templates, read on first use (a bean proxy also runs the constructor, so it must not do I/O). */
    private synchronized Map<String, Entry> templates() {
        if (templates == null) {
            reload();
        }
        return templates;
    }

    public synchronized void reload() {
        var loaded = new LinkedHashMap<String, Entry>();
        for (var name : builtInFiles()) {
            var json = resource(name);
            if (json != null) {
                parse(json, "built-in " + name).ifPresent(t -> loaded.put(t.id(), new Entry(t, true, null)));
            }
        }
        if (Files.isDirectory(userDir)) {
            try (var files = Files.list(userDir)) {
                files.filter(f -> f.getFileName().toString().endsWith(".json")).sorted().forEach(file -> {
                    try {
                        parse(Files.readString(file), file.toString()).ifPresent(t -> loaded.put(t.id(), new Entry(t, false, file)));
                    } catch (IOException e) {
                        log.warn("Cannot read MIDI template {}: {}", file, e.toString());
                    }
                });
            } catch (IOException e) {
                log.warn("Cannot list MIDI templates in {}: {}", userDir, e.toString());
            }
        }
        templates = Collections.unmodifiableMap(loaded); // in the order of the index, so the first template for a device is suggested first
    }

    private List<String> builtInFiles() {
        var index = resource("index.json");
        if (index == null) {
            return List.of();
        }
        try {
            return JsonMapper.builderWithJackson2Defaults().build().readValue(index, new TypeReference<List<String>>() {
            });
        } catch (JacksonException e) {
            log.warn("Cannot read the built-in MIDI template index: {}", e.toString());
            return List.of();
        }
    }

    @Nullable
    private String resource(String name) {
        try (InputStream in = MidiTemplateRegistry.class.getResourceAsStream("/" + resourceDir + "/" + name)) {
            return in == null ? null : new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            log.warn("Cannot read built-in MIDI template {}: {}", name, e.toString());
            return null;
        }
    }

    private static Optional<MidiTemplate> parse(String json, String source) {
        try {
            var template = MidiTemplate.read(json);
            var problems = MidiTemplateValidator.problems(template);
            if (!problems.isEmpty()) {
                log.warn("Skipping MIDI template {}: {}", source, String.join("; ", problems));
                return Optional.empty();
            }
            return Optional.of(template);
        } catch (IllegalArgumentException e) {
            log.warn("Skipping MIDI template {}: {}", source, e.getMessage());
            return Optional.empty();
        }
    }

    public List<MidiTemplate> all() {
        return templates().values().stream().map(Entry::template).toList();
    }

    public List<TemplateInfo> infos() {
        return templates().values().stream().map(MidiTemplateRegistry::info).toList();
    }

    public Optional<MidiTemplate> find(String id) {
        return Optional.ofNullable(templates().get(id)).map(Entry::template);
    }

    public Optional<TemplateInfo> info(String id) {
        return Optional.ofNullable(templates().get(id)).map(MidiTemplateRegistry::info);
    }

    private static TemplateInfo info(Entry e) {
        return new TemplateInfo(e.template().id(), e.template().name(), e.template().author(), e.builtIn(),
                e.builtIn() && e.template().controls().stream().allMatch(c -> c.input() == null && c.outputs().isEmpty()));
    }

    /** Templates whose port-name rule matches {@code portName}. */
    public List<TemplateInfo> suggestionsFor(String portName) {
        var port = portName.toLowerCase(Locale.ROOT);
        var result = new ArrayList<TemplateInfo>();
        for (var entry : templates().values()) {
            var match = entry.template().match();
            if (match != null && StringUtils.isNotBlank(match.portName()) && port.contains(match.portName().toLowerCase(Locale.ROOT))) {
                result.add(info(entry));
            }
        }
        return result;
    }

    /** Stores a user template as {@code <id>.json}; throws {@link IllegalArgumentException} with the problems. */
    public synchronized MidiTemplate saveUser(MidiTemplate template) {
        var problems = new ArrayList<>(MidiTemplateValidator.problems(template));
        if (template.id() == null || !SAFE_ID.matcher(template.id()).matches()) {
            problems.add("The id may only hold letters, digits, '.', '_' and '-'");
        }
        if (!problems.isEmpty()) {
            throw new IllegalArgumentException(String.join("; ", problems));
        }
        try {
            Files.createDirectories(userDir);
            var existing = templates().get(template.id());
            if (existing != null && existing.file() != null && !existing.file().getFileName().toString().equals(template.id() + ".json")) {
                Files.deleteIfExists(existing.file());
            }
            Files.writeString(userDir.resolve(template.id() + ".json"), template.write());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        reload();
        return template;
    }

    public static final int MAX_IMPORT = 256 * 1024;

    /**
     * Adds a template someone shared as a user template. One whose id is taken replaces the user's template of that id
     * when {@code replace} is set; otherwise, and always when the taken id is a built-in's, it is kept next to it with a
     * new id, named "… (copy)". Throws {@link IllegalArgumentException} for one that is too large or not a valid template.
     */
    public synchronized MidiTemplate importUser(String json, boolean replace) {
        if (json == null || json.length() > MAX_IMPORT) {
            throw new IllegalArgumentException("This template is too large");
        }
        var template = MidiTemplate.read(json);
        if (template.id() == null || template.name() == null) {
            throw new IllegalArgumentException("This template has no id or name");
        }
        var taken = info(template.id());
        if (taken.isPresent() && (!replace || taken.get().builtIn())) {
            template = new MidiTemplate(template.formatVersion(), UUID.randomUUID().toString(), template.name() + " (copy)", template.author(),
                    template.description(), template.match(), template.controls(), template.layout(), template.setups(), template.mackieStrip());
        }
        return saveUser(template);
    }

    /** Removes the user's template {@code id}; a built-in it replaced comes back. */
    public synchronized void deleteUser(String id) {
        var entry = templates().get(id);
        if (entry == null || entry.file() == null) {
            return;
        }
        try {
            Files.deleteIfExists(entry.file());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        reload();
    }
}
