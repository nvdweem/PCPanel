package com.getpcpanel.agent;

import java.io.IOException;
import java.util.List;
import java.util.regex.Pattern;

import javax.annotation.Nullable;

import org.apache.commons.lang3.StringUtils;

import com.getpcpanel.agent.dto.AgentAppDto;
import com.getpcpanel.agent.rest.AgentAddress;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import lombok.extern.log4j.Log4j2;
import tools.jackson.core.JacksonException;
import tools.jackson.core.util.DefaultIndenter;
import tools.jackson.core.util.DefaultPrettyPrinter;
import tools.jackson.core.util.Separators;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.cfg.JsonNodeFeature;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Known agents whose own configuration can be given PCPanel's address, so connecting one takes a click. Only the entry
 * named {@value #NAME} is ever added, changed or removed; a file that can't be read as expected is left alone. The entry
 * holds no secret: the agent logs in itself ({@link AgentOAuth}).
 */
@Log4j2
@ApplicationScoped
public class AgentApps {
    static final String NAME = "pcpanel";

    /** An agent: the folder that shows it is there, its configuration file (both in the home folder), and how to log in. */
    enum App {
        claudeCode("Claude Code", ".claude", ".claude.json", "In Claude Code, type /mcp, pick pcpanel and sign in.") {
            @Override
            void fill(ObjectNode entry, String address) {
                entry.put("type", "http").put("url", address);
            }
        },
        codex("Codex", ".codex", ".codex/config.toml", "In a terminal, run: codex mcp login pcpanel"),
        gemini("Gemini CLI", ".gemini", ".gemini/settings.json", "In Gemini CLI, type /mcp auth pcpanel") {
            @Override
            void fill(ObjectNode entry, String address) {
                entry.put("httpUrl", address);
            }
        },
        copilot("GitHub Copilot", ".copilot", ".copilot/mcp-config.json", "Restart Copilot, which then asks you to sign in to pcpanel.") {
            @Override
            void fill(ObjectNode entry, String address) {
                entry.put("type", "http").put("url", address).putArray("tools").add("*");
            }
        };

        final String label;
        final String folder;
        final String file;
        final String signIn;

        App(String label, String folder, String file, String signIn) {
            this.label = label;
            this.folder = folder;
            this.file = file;
            this.signIn = signIn;
        }

        void fill(ObjectNode entry, String address) {
            throw new IllegalStateException(label + " has no JSON configuration");
        }

        boolean isToml() {
            return file.endsWith(".toml");
        }
    }

    private static final String SERVERS = "mcpServers";
    /** The header of our table or of one inside it, and of any table. */
    private static final Pattern OUR_TABLE = Pattern.compile("\\s*\\[\\s*mcp_servers\\s*\\.\\s*(\"pcpanel\"|'pcpanel'|pcpanel)\\s*(\\.[^\\]]*)?\\]\\s*(#.*)?");
    private static final Pattern ANY_TABLE = Pattern.compile("\\s*\\[.*");
    private static final Pattern URL = Pattern.compile("\\s*url\\s*=\\s*[\"']([^\"']*)[\"'].*");

    private final HomeFiles files;
    /** Keeps numbers as they are written: these files hold more than ours. */
    private final ObjectMapper json = JsonMapper.builderWithJackson2Defaults()
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .disable(JsonNodeFeature.STRIP_TRAILING_BIGDECIMAL_ZEROES)
            .build();

    @Inject
    public AgentApps(HomeFiles files) {
        this.files = files;
    }

    /** The known agents: whether each is on this computer and has {@code address}, by whichever name of this computer. */
    public List<AgentAppDto> list(String address) {
        return List.of(App.values()).stream().map(app -> show(app, address)).toList();
    }

    private AgentAppDto show(App app, String address) {
        var found = false;
        var connected = false;
        try {
            found = files.exists(app.folder) || files.exists(app.file);
            var text = found ? files.read(app.file) : null;
            connected = text != null && AgentAddress.same(address, app.isToml() ? tomlUrl(text) : jsonUrl(text));
        } catch (IOException | AgentException e) {
            log.debug("Unable to read the configuration of {}", app.label, e);
        }
        return new AgentAppDto(app.name(), app.label, "~/" + app.file, app.signIn, found, connected);
    }

    /** Puts {@code address} in the agent's configuration. */
    public synchronized void connect(String id, String address) {
        change(app(id), address);
    }

    /** Takes PCPanel out of the agent's configuration. */
    public synchronized void disconnect(String id) {
        change(app(id), null);
    }

    private void change(App app, @Nullable String address) {
        try {
            if (!files.exists(app.folder) && !files.exists(app.file)) {
                throw new AgentException(app.label + " is not on this computer");
            }
            var before = files.read(app.file);
            var after = app.isToml() ? toml(StringUtils.defaultString(before), address) : json(app, before, address);
            if (after.equals(before) || (before == null && address == null)) {
                return;
            }
            files.write(app.file, before, after);
            log.info("{} PCPanel {} the configuration of {}", address == null ? "Removed" : "Added", address == null ? "from" : "to", app.label);
        } catch (IOException e) {
            log.warn("Unable to change ~/{}", app.file, e);
            throw new AgentException("~/" + app.file + " could not be changed");
        }
    }

    private static App app(String id) {
        for (var app : App.values()) {
            if (app.name().equals(id)) {
                return app;
            }
        }
        throw new AgentException("Unknown agent " + id);
    }

    // ── JSON ──────────────────────────────────────────────────────────────────

    private String json(App app, @Nullable String before, @Nullable String address) {
        var root = StringUtils.isBlank(before) ? json.createObjectNode() : parse(app, before);
        var servers = root.get(SERVERS);
        if (servers != null && !servers.isObject()) {
            throw unexpected(app);
        }
        if (address == null) {
            if (servers == null || ((ObjectNode) servers).remove(NAME) == null) {
                return StringUtils.defaultString(before);
            }
        } else {
            var entry = json.createObjectNode();
            app.fill(entry, address);
            (servers == null ? root.putObject(SERVERS) : (ObjectNode) servers).set(NAME, entry);
        }
        try {
            var text = json.writer().with(printer()).writeValueAsString(root);
            return before != null && before.endsWith("\n") ? text + "\n" : text;
        } catch (JacksonException e) {
            throw new IllegalStateException(e);
        }
    }

    private ObjectNode parse(App app, String text) {
        try {
            if (json.readTree(text) instanceof ObjectNode root) {
                return root;
            }
        } catch (JacksonException e) {
            log.debug("Unexpected configuration of {}", app.label, e);
        }
        throw unexpected(app);
    }

    /** A file with comments ends here too: writing it back would lose them. */
    private static AgentException unexpected(App app) {
        return new AgentException("~/" + app.file + " has something PCPanel can't keep, such as comments. Add the address to it yourself");
    }

    @Nullable
    private String jsonUrl(String text) {
        try {
            JsonNode entry = json.readTree(text).path(SERVERS).path(NAME);
            return entry.path("url").asString(entry.path("httpUrl").asString(null));
        } catch (JacksonException e) {
            return null;
        }
    }

    /** As {@code JSON.stringify(value, null, 2)}, which the agents write their files with. */
    private static DefaultPrettyPrinter printer() {
        var separators = Separators.createDefaultInstance().withObjectNameValueSpacing(Separators.Spacing.AFTER)
                                   .withObjectEmptySeparator("").withArrayEmptySeparator("");
        var indenter = new DefaultIndenter("  ", "\n");
        var printer = new DefaultPrettyPrinter(separators);
        printer.indentObjectsWith(indenter);
        printer.indentArraysWith(indenter);
        return printer;
    }

    // ── TOML ──────────────────────────────────────────────────────────────────

    /** Codex keeps comments and layout of its own in its file, so only the lines of our table are touched. */
    private static String toml(String before, @Nullable String address) {
        var kept = new StringBuilder();
        var ours = false;
        for (var line : before.split("(?<=\n)")) {
            var bare = line.stripTrailing();
            if (OUR_TABLE.matcher(bare).matches()) {
                ours = true;
            } else if (ANY_TABLE.matcher(bare).matches()) {
                ours = false;
            }
            if (!ours) {
                kept.append(line);
            }
        }
        if (address == null) {
            return kept.toString();
        }
        var rest = kept.toString().stripTrailing();
        if (Pattern.compile("(?m)^\\s*mcp_servers\\s*(=|\\.\\s*[\"']?pcpanel)").matcher(rest).find()) {
            throw new AgentException("~/" + App.codex.file + " lists its servers in a way PCPanel can't add to. Add the address to it yourself");
        }
        return (rest.isEmpty() ? "" : rest + "\n\n") + "[mcp_servers." + NAME + "]\nurl = \"" + address + "\"\n";
    }

    @Nullable
    private static String tomlUrl(String text) {
        var ours = false;
        for (var line : text.split("\\R")) {
            if (ANY_TABLE.matcher(line).matches()) {
                var table = OUR_TABLE.matcher(line);
                ours = table.matches() && table.group(2) == null;
            } else if (ours) {
                var url = URL.matcher(line);
                if (url.matches()) {
                    return url.group(1);
                }
            }
        }
        return null;
    }
}
