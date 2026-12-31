package com.getpcpanel.integration.keyboard.platform.osx;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.parallel.Isolated;

import com.getpcpanel.util.os.ProcessHelper;
import com.sun.net.httpserver.HttpServer;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Runs the PCPanel app named by {@code -Dpcpanel.shortcut.app} (its executable), sets shortcuts through the settings as the page does, and
 * presses their keys while Finder is in front. The shortcuts ask addresses of this test. The app's data and log stay in {@code target/shortcut-app}.
 */
@Isolated
@EnabledOnOs(OS.MAC)
@EnabledIfSystemProperty(named = "pcpanel.shortcut.app", matches = ".+")
class ShortcutAppMacTest {
    private static final Path DATA = Path.of("target", "shortcut-app").toAbsolutePath();
    private static final Duration SOON = Duration.ofSeconds(10);
    /** As a finger does: the web requests of a press and a release go out apart, so without time between them either can arrive first. */
    private static final double TAP_S = 0.2;

    private record Asked(String path, long nanos) {
    }

    private final JsonMapper json = JsonMapper.builder().build();
    /** HTTP/2 names no {@code Host}, which PCPanel asks of every request. */
    private final HttpClient http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();
    private final ProcessHelper processes = new ProcessHelper();
    private final List<Asked> asked = new CopyOnWriteArrayList<>();
    private HttpServer server;
    private Process app;
    private Path log;
    private int port;
    private int starts;

    @BeforeEach
    void start() throws Exception {
        Files.createDirectories(DATA);
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            asked.add(new Asked(exchange.getRequestURI().getPath(), System.nanoTime()));
            exchange.sendResponseHeaders(204, -1);
            exchange.close();
        });
        server.start();
        startApp();
    }

    @AfterEach
    void stop() {
        if (app != null) {
            ProcessHelper.stop(app);
        }
        server.stop(0);
    }

    @Test
    void shortcutsWorkInTheAppWhileAnotherAppIsInFront() throws Exception {
        set("Ctrl+Alt+K");
        osascript("tell application \"Finder\" to activate");

        // held for a second: one press, and the release when the key comes up
        press("k", 1);
        awaitAsked("/down", "/up");
        var held = Duration.ofNanos(asked.get(1).nanos() - asked.get(0).nanos());
        assertTrue(held.toMillis() >= 800, "held for " + held);

        asked.clear();
        request("PUT", "/api/shortcuts/recording", "{\"recording\": true}");
        Thread.sleep(1_000);
        press("k", TAP_S);
        Thread.sleep(1_000);
        assertEquals(List.of(), asked, "a shortcut ran while keys were recorded");
        request("PUT", "/api/shortcuts/recording", "{\"recording\": false}");
        Thread.sleep(1_000);
        press("k", TAP_S);
        awaitAsked("/down", "/up");

        asked.clear();
        set("Ctrl+Alt+J");
        press("k", TAP_S);
        Thread.sleep(1_000);
        assertEquals(List.of(), asked, "the keys from before the change still work");
        press("j", TAP_S);
        awaitAsked("/down", "/up");

        asked.clear();
        set("Ctrl+Alt");
        osascript("""
                tell application "System Events"
                    key down control
                    key down option
                    delay 1
                    key up option
                    key up control
                end tell""");
        awaitAsked("/down", "/up");
        asked.clear();
        press("k", 1);
        Thread.sleep(1_000);
        assertEquals(List.of(), asked, "a longer combination ran the shortcut of only its modifiers");
        set("Ctrl+Alt+J");

        asked.clear();
        request("POST", "/api/system/quit", "");
        assertTrue(app.waitFor(15, TimeUnit.SECONDS), "PCPanel is still running");
        startApp();
        awaitActive();
        osascript("tell application \"Finder\" to activate");
        press("j", TAP_S);
        awaitAsked("/down", "/up");

        for (var start = 1; start <= starts; start++) {
            assertEquals(List.of(), Files.readAllLines(DATA.resolve("app-" + start + ".log")).stream().filter(l -> l.contains("ERROR") || l.contains("MissingReflection")).toList());
        }
    }

    private void set(String keys) throws Exception {
        var settings = (ObjectNode) get("/api/settings");
        settings.set("shortcuts", json.readTree("""
                [{"id": "a", "keys": "%s", "pressed": %s, "released": %s}]""".formatted(keys, asks("down"), asks("up"))));
        request("PUT", "/api/settings", json.writeValueAsString(settings));
        Thread.sleep(1_000);
        awaitActive();
    }

    private String asks(String path) {
        return """
                {"type": "allAtOnce", "commands": [{"_type": "output.http-request", "method": "GET", "url": "http://127.0.0.1:%d/%s"}]}""".formatted(server.getAddress().getPort(), path);
    }

    private void awaitActive() throws Exception {
        until("the shortcut is active", () -> "ACTIVE".equals(get("/api/shortcuts").path("states").path(0).path("status").asString("")));
        Thread.sleep(1_000); // a shortcut counts as active until macOS refused it
        assertEquals("ACTIVE", get("/api/shortcuts").path("states").path(0).path("status").asString(""));
    }

    private void press(String key, double seconds) throws Exception {
        osascript("""
                tell application "System Events"
                    key down control
                    key down option
                    key down "%s"
                    delay %s
                    key up "%s"
                    key up option
                    key up control
                end tell""".formatted(key, seconds, key));
    }

    private void awaitAsked(String... paths) throws Exception {
        until("the shortcut ran", () -> asked.size() >= paths.length);
        Thread.sleep(500);
        assertEquals(List.of(paths), asked.stream().map(Asked::path).toList());
    }

    private void startApp() throws Exception {
        starts++;
        log = DATA.resolve("app-" + starts + ".log");
        try (var free = new ServerSocket(0)) {
            port = free.getLocalPort();
        }
        app = new ProcessHelper() {
            @Override
            protected ProcessBuilder builder(String... command) {
                var builder = super.builder(command).redirectErrorStream(true).redirectOutput(log.toFile());
                builder.environment().put("PCPANEL_ROOT", DATA.resolve("data").toString());
                return builder;
            }
        }.builder(System.getProperty("pcpanel.shortcut.app"), "skipfilecheck", "quiet", "-Dquarkus.http.port=" + port, "-Dpcpanel.http.require-session=false").start();
        until("PCPanel answers", Duration.ofSeconds(90), () -> {
            assertTrue(app.isAlive(), "PCPanel exited, see " + log);
            try {
                return send("GET", "/api/shortcuts", "").statusCode() == 200;
            } catch (IOException e) {
                return false;
            }
        });
    }

    private void osascript(String script) throws Exception {
        var result = processes.run(Duration.ofSeconds(20), "osascript", "-e", script);
        assertTrue(result.succeeded(), script + ": " + result);
    }

    private JsonNode get(String path) throws Exception {
        return json.readTree(request("GET", path, ""));
    }

    private String request(String method, String path, String body) throws Exception {
        var response = send(method, path, body);
        assertEquals(2, response.statusCode() / 100, method + " " + path + ": " + response.statusCode() + " " + response.body());
        return response.body();
    }

    private HttpResponse<String> send(String method, String path, String body) throws IOException, InterruptedException {
        return http.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path)).timeout(Duration.ofSeconds(20))
                                    .header("Content-Type", "application/json").method(method, HttpRequest.BodyPublishers.ofString(body)).build(),
                HttpResponse.BodyHandlers.ofString());
    }

    private static void until(String what, Callable<Boolean> check) throws Exception {
        until(what, SOON, check);
    }

    private static void until(String what, Duration patience, Callable<Boolean> check) throws Exception {
        var deadline = System.nanoTime() + patience.toNanos();
        while (!check.call()) {
            assertTrue(System.nanoTime() < deadline, "It did not happen that " + what);
            Thread.sleep(100);
        }
    }
}
