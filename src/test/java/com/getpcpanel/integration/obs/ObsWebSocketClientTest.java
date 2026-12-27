package com.getpcpanel.integration.obs;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import io.vertx.core.Vertx;
import io.vertx.core.http.HttpServer;
import io.vertx.core.http.ServerWebSocket;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/**
 * Drives {@link ObsWebSocketClient} against an in-process fake OBS WebSocket 5 server that validates
 * requests the way obs-websocket does.
 */
class ObsWebSocketClientTest {
    private static final ObjectMapper MAPPER = JsonMapper.builderWithJackson2Defaults().build();
    private static final String PASSWORD = "secret";
    private static final String SALT = "c2FsdA==";
    private static final String CHALLENGE = "Y2hhbGxlbmdl";
    /**
     * How long a connection may take to open and identify. Generous on purpose: whichever test runs first
     * pays for starting Vert.x and the shared HttpClient, which under the native-image tracing agent took
     * 4 s on a fast machine and over 5 s on the macOS Intel runner. A normal connection takes milliseconds.
     */
    private static final long CONNECT_TIMEOUT_MS = 30_000;

    private static Vertx vertx;
    private final List<JsonNode> requests = Collections.synchronizedList(new ArrayList<>());
    private final List<JsonNode> identified = Collections.synchronizedList(new ArrayList<>());
    private HttpServer server;
    private ObsWebSocketClient client;

    @BeforeAll
    static void startVertx() {
        vertx = Vertx.vertx();
    }

    @AfterAll
    static void stopVertx() throws Exception {
        vertx.close().toCompletionStage().toCompletableFuture().get(5, TimeUnit.SECONDS);
    }

    @AfterEach
    void tearDown() throws Exception {
        if (client != null) {
            client.disconnect();
        }
        if (server != null) {
            server.close().toCompletionStage().toCompletableFuture().get(5, TimeUnit.SECONDS);
        }
    }

    @Test
    void setSourceVolumeSendsAVolumeFieldObsAccepts() throws Exception {
        var port = startServer(true);
        client = connect(port, PASSWORD);

        client.setSourceVolume("Desktop Audio", 100);
        client.setSourceVolume("Desktop Audio", 50);
        client.setSourceVolume("Desktop Audio", 0);

        var sets = awaitRequests("SetInputVolume", 3);
        assertEquals(0.0, sets.get(0).path("inputVolumeDb").asDouble(0), 1e-6);
        assertEquals(-48.5, sets.get(1).path("inputVolumeDb").asDouble(0), 1e-6);
        assertEquals(-97.0, sets.get(2).path("inputVolumeDb").asDouble(0), 1e-6);
    }

    @Test
    void aRejectedRequestFailsInsteadOfLookingSuccessful() throws Exception {
        var port = startServer(true);
        client = connect(port, PASSWORD);

        var future = client.requestAsync("SetInputVolume", MAPPER.createObjectNode().put("inputName", "Desktop Audio"));

        var failure = future.handle((r, ex) -> ex).get(5, TimeUnit.SECONDS);
        assertTrue(failure != null && failure.getMessage().contains("You must specify one volume field"), "got " + failure);
    }

    @Test
    void aBurstOfWritesFromManyThreadsAllReachObs() throws Exception {
        var port = startServer(true);
        client = connect(port, PASSWORD);

        var threads = 8;
        var perThread = 50;
        var start = new CountDownLatch(1);
        var pool = new ArrayList<Thread>();
        for (var t = 0; t < threads; t++) {
            var th = new Thread(() -> {
                try {
                    start.await();
                } catch (InterruptedException e) {
                    return;
                }
                for (var i = 0; i < perThread; i++) {
                    client.setSourceVolume("Mic/Aux", i % 101);
                }
            });
            th.start();
            pool.add(th);
        }
        start.countDown();
        for (var th : pool) {
            th.join();
        }

        awaitRequests("SetInputVolume", threads * perThread);
        assertEquals(List.of("Desktop Audio", "Mic/Aux"), client.getSourcesWithAudio());
    }

    @Test
    void connectsWhenObsHasAuthenticationDisabledEvenWithAPasswordSaved() throws Exception {
        var port = startServer(false);
        client = connect(port, PASSWORD);

        assertEquals(List.of("Desktop Audio", "Mic/Aux"), client.getSourcesWithAudio());
    }

    @Test
    void connectsWhenObsHasAuthenticationDisabledAndNoPassword() throws Exception {
        var port = startServer(false);
        client = connect(port, "");

        assertEquals(List.of("Desktop Audio", "Mic/Aux"), client.getSourcesWithAudio());
    }

    @Test
    void followsWhetherObsRecordsAndStreams() throws Exception {
        var port = startServer(false);
        var changes = new java.util.concurrent.ConcurrentHashMap<ObsOutput, ObsOutput.State>();
        var c = new ObsWebSocketClient(MAPPER, "", connected -> {}, e -> {});
        c.onOutputChange(changes::put);
        client = c;
        c.connect("127.0.0.1", port, CONNECT_TIMEOUT_MS);
        for (var i = 0; i < 500 && changes.size() < 2; i++) {
            Thread.sleep(20);
        }

        assertEquals(new ObsOutput.State(true, false), changes.get(ObsOutput.stream), "a pushed state change");
        assertEquals(new ObsOutput.State(true, true), changes.get(ObsOutput.record), "a paused recording still runs, though OBS pushes it as inactive");
        assertTrue((identified.getFirst().path("eventSubscriptions").asInt(0) & (1 << 6)) != 0, "subscribed to outputs");
        var states = c.getOutputStates();
        assertEquals(new ObsOutput.State(true, true), states.get(ObsOutput.record));
        assertFalse(states.containsKey(ObsOutput.replayBuffer), "an output OBS refuses to report is left out");
    }

    @Test
    void followsTheSceneAndTheVolumes() throws Exception {
        var port = startServer(false);
        var scene = new java.util.concurrent.atomic.AtomicReference<String>();
        var volumes = new java.util.concurrent.ConcurrentHashMap<String, Integer>();
        var c = new ObsWebSocketClient(MAPPER, "", connected -> {}, e -> {});
        c.onSceneChange(scene::set, () -> {});
        c.onVolumeChange(volumes::put);
        client = c;
        c.connect("127.0.0.1", port, CONNECT_TIMEOUT_MS);
        for (var i = 0; i < 500 && volumes.isEmpty(); i++) {
            Thread.sleep(20);
        }

        assertEquals("Game", scene.get());
        assertEquals(50, volumes.get("Mic/Aux"), "0-100, as a dial sets it");
        assertTrue((identified.getFirst().path("eventSubscriptions").asInt(0) & (1 << 2)) != 0, "subscribed to scenes");
        assertEquals(new ObsWebSocketClient.Scenes("Game", List.of("Pause", "Game")), c.getSceneState());
        assertEquals(java.util.Map.of("Desktop Audio", 100, "Mic/Aux", 0), c.getSourceVolumes());
        assertEquals(3_723_000, c.getDuration(ObsOutput.record));
        assertEquals(-1, c.getDuration(ObsOutput.stream), "no answer is no time");
    }

    @Test
    void theRunTimeCountsOnUnlessPaused() {
        assertEquals("1:02:04", new ObsRunTime(3_723_000, 1_000, true).text(2_500));
        assertEquals("1:02:03", new ObsRunTime(3_723_000, 1_000, false).text(9_000));
        assertEquals("0:00:00", new ObsRunTime(0, 1_000, true).text(500));
    }

    @Test
    void doesNotConnectWithAWrongPassword() throws Exception {
        var port = startServer(true);
        client = new ObsWebSocketClient(MAPPER, "wrong", c -> {}, e -> {});
        client.connect("127.0.0.1", port, CONNECT_TIMEOUT_MS);
        Thread.sleep(500);

        assertFalse(client.isConnected());
    }

    private ObsWebSocketClient connect(int port, String password) throws Exception {
        var c = new ObsWebSocketClient(MAPPER, password, connected -> {}, e -> {});
        var until = System.currentTimeMillis() + CONNECT_TIMEOUT_MS;
        c.connect("127.0.0.1", port, CONNECT_TIMEOUT_MS);
        while (!c.isConnected() && System.currentTimeMillis() < until) {
            Thread.sleep(20);
        }
        assertTrue(c.isConnected(), "client did not identify");
        return c;
    }

    private List<JsonNode> awaitRequests(String type, int count) throws InterruptedException {
        List<JsonNode> matching = List.of();
        for (var i = 0; i < 250; i++) {
            synchronized (requests) {
                matching = requests.stream().filter(r -> type.equals(r.path("requestType").asString(""))).map(r -> r.path("requestData")).toList();
            }
            if (matching.size() >= count) {
                return matching;
            }
            Thread.sleep(20);
        }
        throw new AssertionError("expected " + count + " " + type + " requests, OBS received " + matching.size());
    }

    private int startServer(boolean authRequired) throws Exception {
        server = vertx.createHttpServer()
                                 .webSocketHandler(ws -> handle(ws, authRequired))
                                 .listen(0, "127.0.0.1")
                                 .toCompletionStage().toCompletableFuture().get(CONNECT_TIMEOUT_MS, TimeUnit.MILLISECONDS);
        return server.actualPort();
    }

    private void handle(ServerWebSocket ws, boolean authRequired) {
        var hello = MAPPER.createObjectNode().put("op", 0);
        var d = hello.putObject("d").put("obsWebSocketVersion", "5.5.0").put("rpcVersion", 1);
        if (authRequired) {
            d.putObject("authentication").put("salt", SALT).put("challenge", CHALLENGE);
        }
        ws.writeTextMessage(hello.toString());
        ws.textMessageHandler(text -> {
            try {
                var msg = MAPPER.readTree(text);
                switch (msg.path("op").asInt(0)) {
                    case 1 -> {
                        if (authRequired && !expectedAuth().equals(msg.path("d").path("authentication").asString(""))) {
                            ws.close((short) 4009, "Authentication failed.");
                            return;
                        }
                        identified.add(msg.path("d"));
                        ws.writeTextMessage("{\"op\":2,\"d\":{\"negotiatedRpcVersion\":1}}");
                        ws.writeTextMessage("{\"op\":5,\"d\":{\"eventType\":\"StreamStateChanged\",\"eventIntent\":64,"
                                + "\"eventData\":{\"outputActive\":true,\"outputState\":\"OBS_WEBSOCKET_OUTPUT_STARTED\"}}}");
                        ws.writeTextMessage("{\"op\":5,\"d\":{\"eventType\":\"RecordStateChanged\",\"eventIntent\":64,"
                                + "\"eventData\":{\"outputActive\":false,\"outputState\":\"OBS_WEBSOCKET_OUTPUT_PAUSED\"}}}");
                        ws.writeTextMessage("{\"op\":5,\"d\":{\"eventType\":\"CurrentProgramSceneChanged\",\"eventData\":{\"sceneName\":\"Game\"}}}");
                        ws.writeTextMessage("{\"op\":5,\"d\":{\"eventType\":\"InputVolumeChanged\",\"eventData\":{\"inputName\":\"Mic/Aux\",\"inputVolumeDb\":-48.5}}}");
                    }
                    case 6 -> respond(ws, msg.path("d"));
                    default -> {
                    }
                }
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        });
    }

    private void respond(ServerWebSocket ws, JsonNode req) {
        requests.add(req);
        var type = req.path("requestType").asString("");
        var data = req.path("requestData");
        var resp = MAPPER.createObjectNode().put("op", 7);
        var d = resp.putObject("d").put("requestType", type).put("requestId", req.path("requestId").asString(""));
        var status = d.putObject("requestStatus");
        switch (type) {
            case "GetInputList" -> {
                status.put("result", true).put("code", 100);
                var inputs = d.putObject("responseData").putArray("inputs");
                inputs.addObject().put("inputName", "Desktop Audio");
                inputs.addObject().put("inputName", "Mic/Aux");
            }
            case "GetRecordStatus" -> {
                status.put("result", true).put("code", 100);
                d.putObject("responseData").put("outputActive", true).put("outputPaused", true).put("outputDuration", 3_723_000);
            }
            case "GetSceneList" -> {
                status.put("result", true).put("code", 100);
                var scenes = d.putObject("responseData").put("currentProgramSceneName", "Game").putArray("scenes");
                scenes.addObject().put("sceneName", "Pause");
                scenes.addObject().put("sceneName", "Game");
            }
            case "GetInputVolume" -> {
                status.put("result", true).put("code", 100);
                d.putObject("responseData").put("inputVolumeDb", data.path("inputName").asString("").startsWith("Mic") ? -100 : 0);
            }
            case "GetReplayBufferStatus" -> status.put("result", false).put("code", 604).put("comment", "Replay buffer is not enabled.");
            case "SetInputVolume" -> {
                if (data.has("inputVolumeMul") == data.has("inputVolumeDb")) {
                    status.put("result", false).put("code", 300).put("comment", "You must specify one volume field.");
                } else {
                    status.put("result", true).put("code", 100);
                }
            }
            default -> status.put("result", true).put("code", 100);
        }
        ws.writeTextMessage(resp.toString());
    }

    private static String expectedAuth() throws Exception {
        var md = MessageDigest.getInstance("SHA-256");
        var secret = Base64.getEncoder().encodeToString(md.digest((PASSWORD + SALT).getBytes(StandardCharsets.UTF_8)));
        md.reset();
        return Base64.getEncoder().encodeToString(md.digest((secret + CHALLENGE).getBytes(StandardCharsets.UTF_8)));
    }
}
