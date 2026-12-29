package com.getpcpanel.agent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.getpcpanel.agent.dto.AgentAppDto;
import com.getpcpanel.util.os.ProcessHelper;

import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

class AgentAppsTest {
    private static final String ADDRESS = "http://127.0.0.1:7654/mcp";
    @TempDir Path root;
    private Path home;
    private AgentApps apps;

    @BeforeEach
    void setUp() throws IOException {
        home = Files.createTempDirectory(root, "home");
        apps = new AgentApps(new HomeFiles(new ProcessHelper(), home));
    }

    private AgentAppDto app(String id) {
        return apps.list(ADDRESS).stream().filter(a -> a.id().equals(id)).findFirst().orElseThrow();
    }

    @Test
    void anAgentThatIsNotThereIsLeftAlone() throws IOException {
        assertFalse(app("claudeCode").found());
        assertThrows(AgentException.class, () -> apps.connect("claudeCode", ADDRESS));
        assertThrows(AgentException.class, () -> apps.connect("other", ADDRESS));
        try (var files = Files.list(home)) {
            assertEquals(0, files.count());
        }
    }

    @Test
    void keepsTheRestOfAJsonFileAsItIs() throws IOException {
        var file = home.resolve(".claude.json");
        var before = """
                {
                  "cost": 0.10,
                  "tiny": 1E-7,
                  "big": 12345678901234567890,
                  "text": "é ☃ \\"q\\"",
                  "empty": {},
                  "none": [],
                  "list": [
                    1,
                    "a"
                  ],
                  "mcpServers": {
                    "mine": {
                      "command": "x"
                    }
                  }
                }""";
        Files.writeString(file, before);
        apps.connect("claudeCode", ADDRESS);
        var after = JsonMapper.builderWithJackson2Defaults().build().readTree(file.toFile());
        assertEquals(ADDRESS, after.at("/mcpServers/pcpanel/url").asString(""));
        assertEquals("http", after.at("/mcpServers/pcpanel/type").asString(""));
        assertTrue(app("claudeCode").connected());
        apps.disconnect("claudeCode");
        assertEquals(before, Files.readString(file));
        assertFalse(app("claudeCode").connected());
    }

    @Test
    void anAddressByLocalhostIsConnectedToo() throws IOException {
        var file = home.resolve(".claude.json");
        Files.writeString(file, "{}");
        for (var same : new String[] { "http://localhost:7654/mcp", "http://[::1]:7654/mcp" }) {
            apps.connect("claudeCode", same);
            assertTrue(app("claudeCode").connected(), same);
        }
        for (var other : new String[] { "http://localhost:7655/mcp", "http://localhost.evil.example:7654/mcp" }) {
            apps.connect("claudeCode", other);
            assertFalse(app("claudeCode").connected(), other);
        }
    }

    @Test
    void refusesAJsonFileItCannotKeep() throws IOException {
        Files.createDirectory(home.resolve(".gemini"));
        var file = home.resolve(".gemini/settings.json");
        for (var text : new String[] { "{ // mine\n}", "[]", "{\"mcpServers\": []}", "{} x" }) {
            Files.writeString(file, text);
            assertThrows(AgentException.class, () -> apps.connect("gemini", ADDRESS), text);
            assertEquals(text, Files.readString(file));
        }
    }

    @Test
    void makesTheFileOfAnAgentWithoutOne() throws IOException {
        Files.createDirectory(home.resolve(".gemini"));
        Files.createDirectory(home.resolve(".copilot"));
        apps.connect("gemini", ADDRESS);
        apps.connect("copilot", ADDRESS);
        var json = JsonMapper.builderWithJackson2Defaults().build();
        assertEquals(ADDRESS, json.readTree(home.resolve(".gemini/settings.json").toFile()).at("/mcpServers/pcpanel/httpUrl").asString(""));
        assertEquals("*", json.readTree(home.resolve(".copilot/mcp-config.json").toFile()).at("/mcpServers/pcpanel/tools/0").asString(""));
        assertTrue(app("gemini").connected());
        assertTrue(app("copilot").connected());
    }

    @Test
    void keepsTheRestOfATomlFile() throws IOException {
        Files.createDirectory(home.resolve(".codex"));
        var file = home.resolve(".codex/config.toml");
        var before = """
                model = "x" # mine

                [mcp_servers.other]
                url = "http://localhost:1/mcp"
                """;
        Files.writeString(file, before);
        assertFalse(app("codex").connected());
        apps.connect("codex", "http://localhost:1/old");
        apps.connect("codex", ADDRESS);
        assertEquals(before + "\n[mcp_servers.pcpanel]\nurl = \"" + ADDRESS + "\"\n", Files.readString(file));
        assertTrue(app("codex").connected());
        Files.writeString(file, Files.readString(file) + "\n[mcp_servers.pcpanel.tools.x]\na = 1\n\n[last]\nb = 2\n");
        apps.disconnect("codex");
        assertEquals(before + "\n[last]\nb = 2\n", Files.readString(file));
        Files.writeString(file, "mcp_servers = { a = 1 }\n");
        assertThrows(AgentException.class, () -> apps.connect("codex", ADDRESS));
    }
}
