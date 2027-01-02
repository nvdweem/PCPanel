package com.getpcpanel.device.provider.midi.platform.osx;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.net.ServerSocket;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.parallel.Isolated;

import com.getpcpanel.integration.volume.platform.osx.MacPlayer;
import com.getpcpanel.util.os.ProcessHelper;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Runs the PCPanel app named by {@code -Dpcpanel.midi.app} (its executable) next to a virtual CoreMIDI device that calls
 * itself an X-TOUCH ONE, and works that device the way a person does: through the app's REST API and the messages the real
 * device sends. The volume is read and changed with AppleScript, so PCPanel's own audio code doesn't judge itself.
 *
 * <p>The tests are one story, in order. The app's data and log stay in {@code target/midi-app}.
 */
@Isolated
@EnabledOnOs(OS.MAC)
@EnabledIfSystemProperty(named = "pcpanel.midi.app", matches = ".+")
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class MidiAppMacTest {
    private static final Path DATA = Path.of("target", "midi-app").toAbsolutePath();
    private static final String NAME = "X-Touch One";
    private static final String ID = "midi:" + NAME;
    private static final String MACKIE = "behringer-x-touch-one-mc";
    private static final String MIDI_REL = "behringer-x-touch-one-midirel";
    private static final Duration SOON = Duration.ofSeconds(5);
    /** The app looks for devices every 5 s. */
    private static final Duration NEXT_SCAN = Duration.ofSeconds(15);
    private static final String VOLUME = """
            {"analog": {"type": "allAtOnce", "commands": [{"_type": "volume.device", "deviceId": "", "isUnMuteOnVolumeChange": false,
             "muteAtZero": false, "dialParams": {"invert": false}}]}}""";

    private final JsonMapper json = JsonMapper.builder().build();
    /** HTTP/2 names no {@code Host}, which PCPanel asks of every request. */
    private final HttpClient http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();
    private final ProcessHelper processes = new ProcessHelper();
    private VirtualMidiDevice device;
    private Process app;
    private int port;
    private int starts;

    @BeforeAll
    void start() throws Exception {
        Files.createDirectories(DATA);
        device = new VirtualMidiDevice(NAME);
        startApp();
    }

    @AfterAll
    void stop() {
        if (app != null) {
            ProcessHelper.stop(app);
        }
        if (device != null) {
            device.close();
        }
    }

    @Test
    @Order(1)
    void findsTheDeviceAndSuggestsItsTemplates() throws Exception {
        var found = detected();

        assertEquals(NAME, found.path("name").asString(""));
        assertFalse(found.path("connected").asBoolean(true), "opened without being added");
        var suggested = found.toString();
        assertTrue(suggested.contains(MACKIE) && suggested.contains(MIDI_REL), suggested);
    }

    @Test
    @Order(2)
    void addingItOpensItAndShowsItsState() throws Exception {
        request("POST", "/api/midi/devices/" + enc(ID) + "/add", "application/json", "{\"templateId\": \"" + MACKIE + "\"}");

        until("the device is connected", SOON, () -> detected().path("connected").asBoolean(false));
        assertEquals("901b7f", device.await("SELECT of its channel", SOON, m -> m.startsWith("901b")));
        device.await("the text of its display", SOON, m -> m.startsWith("f00000661412"));
        device.await("the time", SOON, m -> m.matches("b04[0-9]3[0-9]"));
    }

    @Test
    @Order(3)
    void theFaderSetsTheVolume() throws Exception {
        setVolume(80);
        assign("fader", VOLUME);
        awaitFaderAt(0.80);

        device.send(0x90, 107, 127); // a hand on the fader
        for (var position = 80; position >= 40; position--) {
            pitchBend(position / 100d);
            Thread.sleep(5);
        }
        until("the volume is 40", SOON, () -> Math.abs(volume() - 40) <= 2);
        device.clear();
        device.send(0x90, 107, 0);
        awaitFaderAt(0.40); // let go: the motor is told to stay there
        Thread.sleep(1000);
        assertEquals(40, volume(), 2);
    }

    @Test
    @Order(4)
    void theMotorFaderFollowsTheVolume() throws Exception {
        for (var to : List.of(25, 70, 55)) {
            device.clear();
            setVolume(to);
            awaitFaderAt(to / 100d);
        }
    }

    @Test
    @Order(5)
    void theMuteButtonMutesAndItsLightFollows() throws Exception {
        osascript("set volume without output muted");
        assign("mute", """
                {"button": {"type": "allAtOnce", "commands": [{"_type": "volume.device-mute", "deviceId": "", "muteType": "toggle"}]}}""");
        device.clear();
        device.send(0x90, 19, 127);
        device.send(0x90, 19, 0);

        until("the output is muted", SOON, () -> "true".equals(osascript("output muted of (get volume settings)")));
        device.await("its light on", SOON, "90137f"::equals);
        Thread.sleep(500);
        device.clear();
        osascript("set volume without output muted");
        device.await("its light off", SOON, "901300"::equals);
    }

    @Test
    @Order(6)
    void theDisplayShowsAText() throws Exception {
        device.clear();
        request("PUT", profile() + "/outputs/" + index("display"), "application/json", "{\"text\": \"MacOS\\nMIDI\"}");

        assertEquals("f0000066141215" + "4d61634f532020" + "f7", device.await("its first line", SOON, m -> m.startsWith("f0000066141215")));
        device.await("its second line", SOON, m -> m.startsWith("f000006614124d"));
    }

    @Test
    @Order(7)
    void theEncoderStepsTheVolumeAndItsRingFollows() throws Exception {
        setVolume(50);
        assign("pan", VOLUME);
        device.await("its ring", SOON, m -> m.startsWith("b033"));
        Thread.sleep(500);
        device.clear();
        for (var i = 0; i < 10; i++) {
            device.send(0xB0, 19, 1);
            Thread.sleep(30);
        }
        until("the volume went up 20 %", SOON, () -> Math.abs(volume() - 70) <= 3);
        device.await("its ring", SOON, m -> m.startsWith("b033"));
        awaitFaderAt(0.70); // the fader controls the same volume
    }

    @Test
    @Order(8)
    void learnsFromTheDevice() throws Exception {
        request("POST", "/api/midi/devices/" + enc(ID) + "/learn", "application/json", "");
        for (var i = 0; i < 20; i++) {
            device.send(0xB2, 21, i * 5);
        }
        device.send(0x92, 60, 100);
        device.send(0x82, 60, 0);
        Thread.sleep(500);
        var learned = get("/api/midi/devices/" + enc(ID) + "/learn");
        request("DELETE", "/api/midi/devices/" + enc(ID) + "/learn", "application/json", "");

        assertEquals(2, learned.size(), learned.toString());
        assertTrue(learned.toString().contains("\"cc:2:21\"") && learned.toString().contains("\"note:2:60\""), learned.toString());
    }

    @Test
    @Order(9)
    void triesAnOutput() throws Exception {
        var template = send("GET", "/api/midi/templates/" + MACKIE, "application/json", "").body();
        device.clear();
        request("POST", "/api/midi/devices/" + enc(ID) + "/test-output?control=play", "text/plain", template);

        device.await("its light on", SOON, "905e7f"::equals);
        device.await("its light off", SOON, "905e00"::equals);
    }

    @Test
    @Order(10)
    void comesBackAfterItWasUnplugged() throws Exception {
        for (var away : List.of(7000, 100)) { // seen by a scan, and back before the next one
            device.unplug();
            Thread.sleep(away);
            device.clear();
            device.plugIn();
            device.await("SELECT of its channel", NEXT_SCAN, "901b7f"::equals);
            awaitFaderAt(volume() / 100d);
            assertTrue(connected());
        }
        pitchBendByHand(0.30);
        until("the volume is 30", SOON, () -> Math.abs(volume() - 30) <= 2);
    }

    @Test
    @Order(11)
    void disconnectsAndConnectsByHand() throws Exception {
        request("PUT", "/api/midi/devices/" + enc(ID) + "/connected", "application/json", "{\"on\": false}");
        until("the device is let go", SOON, () -> !connected());
        Thread.sleep(6000);
        assertFalse(connected(), "a scan opened a device that was let go");

        device.clear();
        request("PUT", "/api/midi/devices/" + enc(ID) + "/connected", "application/json", "{\"on\": true}");
        until("the device is connected", SOON, this::connected);
        device.await("SELECT of its channel", SOON, "901b7f"::equals);
    }

    @Test
    @Order(12)
    void aMeterThatLightsOneLedAtATimeIsFilled() throws Exception {
        device.clear();
        request("PUT", "/api/midi/devices/" + enc(ID) + "/template", "application/json", "{\"templateId\": \"" + MIDI_REL + "\"}");
        device.await("the text of its display", SOON, m -> m.startsWith("f0002032414c0007"));
        device.await("the fader's position", SOON, m -> m.startsWith("b046"));

        device.clear();
        request("PUT", profile() + "/outputs/" + index("meter"), "application/json", "{\"level\": \"value\", \"levelValue\": \"100\"}");
        Thread.sleep(3000);
        request("PUT", profile() + "/outputs/" + index("meter"), "application/json", "{\"level\": \"value\", \"levelValue\": \"0\"}");
        device.await("the meter dark", SOON, "b05a00"::equals);
        request("PUT", "/api/midi/devices/" + enc(ID) + "/template", "application/json", "{\"templateId\": \"" + MACKIE + "\"}");
        device.await("SELECT of its channel", SOON, "901b7f"::equals);

        var leds = device.received().stream().filter(m -> m.hex().startsWith("b05a") && !m.hex().equals("b05a00")).toList();
        assertTrue(leds.size() > 100, "LED messages: " + leds.size());
        assertEquals(8, leds.stream().map(VirtualMidiDevice.Received::hex).distinct().count(), "LEDs lit");
        var half = leds.subList(leds.size() / 2, leds.size());
        var rounds = (half.size() - 1) / 8d / ((half.getLast().nanos() - half.getFirst().nanos()) / 1e9);
        System.out.printf("Meter: %d messages, %.0f rounds a second%n", leds.size(), rounds);
    }

    /** The fader controls the output's volume, so its meter shows what plays there. */
    @Test
    @Order(13)
    void theMeterAndTheVisualizerFollowWhatPlays() throws Exception {
        try (var player = new MacPlayer(DATA)) {
            request("PUT", profile() + "/outputs/" + index("meter"), "application/json", "{}"); // no fixed value any more
            device.clear();
            player.play();
            device.await("the meter up", Duration.ofSeconds(15), m -> m.matches("d03[9a-e]"));
            Thread.sleep(1000);
            device.clear();
            visualizer("PLAYING");
            until("the visualizer listens", Duration.ofSeconds(15), () -> !get("/api/visualizer/status").path("listening").isMissingNode()
                    && !get("/api/visualizer/status").path("listening").isNull());
            until("lights of the visualizer are on", SOON, () -> device.received().stream().map(VirtualMidiDevice.Received::hex)
                                                                       .filter(m -> m.matches("90..7f")).distinct().count() >= 3);
            visualizer("OFF");
            Thread.sleep(1000); // it leaves the meter dark, which then shows the sound again
            device.clear();
            device.await("the meter up again", SOON, m -> m.matches("d03[9a-e]"));
            device.clear();
            player.quit();
            device.await("the meter down", SOON, "d030"::equals); // it falls gradually
            device.clear();
            Thread.sleep(3000);
            var after = device.received().stream().map(VirtualMidiDevice.Received::hex).filter(m -> m.matches("d03[1-9a-e]")).toList();
            assertEquals(List.of(), after, "the meter shows sound while nothing plays");
        }
    }

    private void visualizer(String when) throws Exception {
        var path = "/api/devices/" + enc(ID) + "/lighting";
        var lighting = (ObjectNode) get(path);
        lighting.set("visualizer", json.readTree("{\"when\": \"" + when + "\", \"lightsMode\": \"ALL\", \"style\": \"PULSE\", \"sources\": [{\"kind\": \"OUTPUT\"}]}"));
        request("PUT", path, "application/json", lighting.toString());
    }

    @Test
    @Order(14)
    void goesDarkOnExitAndConnectsAgainAtTheNextStart() throws Exception {
        osascript("set volume with output muted");
        device.await("the mute light", SOON, "90137f"::equals);
        device.clear();
        request("POST", "/api/system/quit", "application/json", "");
        assertTrue(app.waitFor(15, TimeUnit.SECONDS), "PCPanel is still running");
        device.await("its light off", SOON, "901300"::equals);
        device.await("SELECT off", SOON, "901b00"::equals);
        device.await("its display empty", SOON, m -> m.equals("f0000066141215" + "20".repeat(7) + "f7"));

        device.clear();
        startApp();
        until("the device is connected", NEXT_SCAN, this::connected);
        device.await("its text", SOON, ("f0000066141215" + "4d61634f532020" + "f7")::equals);
        device.await("the mute light", SOON, "90137f"::equals);
        osascript("set volume without output muted");
        pitchBendByHand(0.60);
        until("the volume is 60", SOON, () -> Math.abs(volume() - 60) <= 2);
    }

    /** Every action and setting there was in 2.1: a value this native image can't read makes the app start empty. */
    @Test
    @Order(15)
    void readsAFullSaveOfAnEarlierVersion() throws Exception {
        ProcessHelper.stop(app);
        var data = Files.createDirectories(DATA.resolve("data-2.1"));
        try (var save = MidiAppMacTest.class.getResourceAsStream("/legacy-saves/profiles-2.1.json")) {
            Files.copy(save, data.resolve("profiles.json"), StandardCopyOption.REPLACE_EXISTING);
        }
        var log = DATA.resolve("app-2.1.log");
        startApp(data, log);

        get("/api/settings");
        assertEquals(List.of(), Files.readAllLines(log).stream().filter(l -> l.contains("Unable to read") || l.contains("could not be read")).toList());
    }

    @Test
    @Order(16)
    void nothingWentWrongInTheLog() throws Exception {
        var problems = new ArrayList<String>();
        for (var start = 1; start <= starts; start++) {
            Files.readAllLines(DATA.resolve("app-" + start + ".log")).stream()
                 .filter(l -> l.contains("ERROR") || l.contains("MissingReflection") || (l.contains("WARN") && l.toLowerCase().contains("midi") && !l.contains("connected again")))
                 .forEach(problems::add);
        }
        assertEquals(List.of(), problems);
    }

    // ── the device ───────────────────────────────────────────────────────

    private void pitchBend(double position) {
        var value = (int) Math.round(position * 16383);
        device.send(0xE3, value & 0x7F, value >> 7);
    }

    private void pitchBendByHand(double position) throws InterruptedException {
        device.send(0x90, 107, 127);
        pitchBend(position);
        Thread.sleep(50);
        device.send(0x90, 107, 0);
    }

    private void awaitFaderAt(double position) throws InterruptedException {
        device.await("the fader's position " + position, SOON, m -> m.startsWith("e3") && Math.abs(positionOf(m) - position) <= 0.02);
    }

    private static double positionOf(String pitchBend) {
        return (Integer.parseInt(pitchBend.substring(2, 4), 16) | Integer.parseInt(pitchBend.substring(4, 6), 16) << 7) / 16383d;
    }

    // ── the Mac ──────────────────────────────────────────────────────────

    private String osascript(String script) throws IOException, InterruptedException {
        var result = processes.run(Duration.ofSeconds(20), "osascript", "-e", script);
        assertTrue(result.succeeded(), script + ": " + result);
        return String.join("\n", result.stdout()).strip();
    }

    private int volume() throws IOException, InterruptedException {
        var volume = osascript("output volume of (get volume settings)");
        assertTrue(volume.matches("\\d+"), "this Mac's output has no volume: " + volume);
        return Integer.parseInt(volume);
    }

    private void setVolume(int to) throws IOException, InterruptedException {
        osascript("set volume output volume " + to);
    }

    // ── the app ──────────────────────────────────────────────────────────

    private void startApp() throws Exception {
        starts++;
        startApp(DATA.resolve("data"), DATA.resolve("app-" + starts + ".log"));
    }

    private void startApp(Path data, Path log) throws Exception {
        try (var free = new ServerSocket(0)) {
            port = free.getLocalPort();
        }
        app = new ProcessHelper() {
            @Override
            protected ProcessBuilder builder(String... command) {
                var builder = super.builder(command).redirectErrorStream(true).redirectOutput(log.toFile());
                builder.environment().put("PCPANEL_ROOT", data.toString());
                return builder;
            }
        }.builder(System.getProperty("pcpanel.midi.app"), "skipfilecheck", "quiet", "-Dquarkus.http.port=" + port,
                "-Dpcpanel.http.require-session=false").start();
        until("PCPanel answers", Duration.ofSeconds(90), () -> {
            assertTrue(app.isAlive(), "PCPanel exited, see " + log);
            try {
                return send("GET", "/api/midi/devices", "application/json", "").statusCode() == 200;
            } catch (IOException e) {
                return false;
            }
        });
    }

    private JsonNode detected() throws Exception {
        var devices = get("/api/midi/devices");
        for (var d : devices) {
            if (ID.equals(d.path("id").asString(""))) {
                return d;
            }
        }
        throw new AssertionError(NAME + " is not among " + devices);
    }

    private boolean connected() throws Exception {
        for (var d : get("/api/midi/devices")) {
            if (ID.equals(d.path("id").asString(""))) {
                return d.path("connected").asBoolean(false);
            }
        }
        return false;
    }

    private void assign(String control, String assignments) throws Exception {
        request("PUT", profile() + "/controls/" + index(control), "application/json", assignments);
    }

    private String profile() throws Exception {
        return "/api/devices/" + enc(ID) + "/profiles/" + enc(get("/api/devices/" + enc(ID)).path("currentProfile").asString(""));
    }

    private int index(String control) throws Exception {
        var layout = get("/api/devices/" + enc(ID)).path("descriptor").path("layout").path("items");
        for (var item : layout) {
            if (control.equals(item.path("controlId").asString(""))) {
                return item.path("index").asInt(-1);
            }
        }
        throw new AssertionError("No control " + control + " in " + layout);
    }

    private JsonNode get(String path) throws Exception {
        return json.readTree(request("GET", path, "application/json", ""));
    }

    private String request(String method, String path, String type, String body) throws Exception {
        var response = send(method, path, type, body);
        assertEquals(2, response.statusCode() / 100, method + " " + path + ": " + response.statusCode() + " " + response.body());
        return response.body();
    }

    private HttpResponse<String> send(String method, String path, String type, String body) throws IOException, InterruptedException {
        return http.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path)).timeout(Duration.ofSeconds(20))
                                    .header("Content-Type", type).method(method, HttpRequest.BodyPublishers.ofString(body)).build(),
                HttpResponse.BodyHandlers.ofString());
    }

    private static String enc(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8).replace("+", "%20");
    }

    private static void until(String what, Duration patience, Callable<Boolean> check) throws Exception {
        var deadline = System.nanoTime() + patience.toNanos();
        while (!check.call()) {
            assertTrue(System.nanoTime() < deadline, "It did not happen that " + what);
            Thread.sleep(100);
        }
    }
}
