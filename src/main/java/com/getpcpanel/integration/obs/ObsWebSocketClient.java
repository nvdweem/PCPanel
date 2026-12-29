package com.getpcpanel.integration.obs;

import java.net.URI;
import com.getpcpanel.util.SharedHttpClient;
import java.net.http.WebSocket;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import com.getpcpanel.util.Util;

import javax.annotation.Nullable;

import lombok.extern.log4j.Log4j2;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * OBS WebSocket protocol 5 client built on java.net.http.WebSocket.
 *
 * <p>Handles: hello/identify handshake, optional SHA-256 password auth,
 * request/response correlation, InputMuteStateChanged events.
 */
@Log4j2
class ObsWebSocketClient implements WebSocket.Listener {

    // OBS WebSocket 5 opcodes
    private static final int OP_HELLO = 0;
    private static final int OP_IDENTIFY = 1;
    private static final int OP_IDENTIFIED = 2;
    private static final int OP_EVENT = 5;
    private static final int OP_REQUEST = 6;
    private static final int OP_REQUEST_RESPONSE = 7;

    // EventSubscriptions bits: Scenes, Inputs (mute and volume), Outputs (recording, streaming, virtual camera, replay buffer)
    private static final int EVENT_SUB_SCENES = 1 << 2;
    private static final int EVENT_SUB_INPUTS = 1 << 3;
    private static final int EVENT_SUB_OUTPUTS = 1 << 6;
    private static final String OUTPUT_PAUSED = "OBS_WEBSOCKET_OUTPUT_PAUSED";

    private static final long REQUEST_TIMEOUT_MS = 5_000;
    private static final double MIN_VOLUME_DB = -97;

    private final ObjectMapper mapper;
    private final String password;
    private final Consumer<Boolean> onConnected;
    private final Consumer<OBSMuteEvent> onMuteChange;

    static final int MAX_MESSAGE_LENGTH = 16 * 1024 * 1024;

    private volatile java.util.function.BiConsumer<ObsOutput, ObsOutput.State> onOutputChange = (output, state) -> {
    };
    private volatile Consumer<String> onSceneChange = scene -> {
    };
    private volatile Runnable onSceneListChange = () -> {
    };
    private volatile java.util.function.BiConsumer<String, Integer> onVolumeChange = (source, volume) -> {
    };
    private volatile WebSocket webSocket;
    private final ConcurrentHashMap<String, CompletableFuture<JsonNode>> pending = new ConcurrentHashMap<>();
    private final StringBuilder textBuffer = new StringBuilder();
    private final Object writeLock = new Object();
    private CompletableFuture<?> writeChain = CompletableFuture.completedFuture(null);
    private volatile boolean connected = false;

    public ObsWebSocketClient(ObjectMapper mapper, String password,
                              Consumer<Boolean> onConnected, Consumer<OBSMuteEvent> onMuteChange) {
        this.mapper = mapper;
        this.password = password;
        this.onConnected = onConnected;
        this.onMuteChange = onMuteChange;
    }

    public void connect(String host, int port, long timeoutMs) throws Exception {
        var uri = URI.create("ws://" + host + ":" + port);
        webSocket = SharedHttpClient.get()
                .newWebSocketBuilder()
                .buildAsync(uri, this)
                .get(timeoutMs, TimeUnit.MILLISECONDS);
    }

    public void disconnect() {
        connected = false;
        if (webSocket != null) {
            webSocket.sendClose(WebSocket.NORMAL_CLOSURE, "bye");
        }
    }

    public boolean isConnected() {
        return connected;
    }

    // --- WebSocket.Listener ---

    @Override
    public void onOpen(WebSocket ws) {
        // OBS sends its HELLO immediately, so onText can fire (and call send()) before
        // connect()'s buildAsync().get() returns and assigns this.webSocket. Capture it here,
        // which the HTTP client always invokes before delivering any text.
        webSocket = ws;
        ws.request(1);
    }

    @Override
    public CompletionStage<?> onText(WebSocket ws, CharSequence data, boolean last) {
        if (textBuffer.length() + (long) data.length() > MAX_MESSAGE_LENGTH) {
            drop(ws);
            return null;
        }
        textBuffer.append(data);
        ws.request(1);
        if (!last) {
            return null;
        }
        var text = textBuffer.toString();
        textBuffer.setLength(0);
        try {
            handleMessage(mapper.readTree(text));
        } catch (Exception e) {
            log.warn("OBS: failed to handle message", e);
        }
        return null;
    }

    @Override
    public CompletionStage<?> onClose(WebSocket ws, int statusCode, String reason) {
        if (connected) {
            connected = false;
            onConnected.accept(false);
        }
        return null;
    }

    @Override
    public void onError(WebSocket ws, Throwable error) {
        log.warn("OBS WebSocket error: {}", error.getMessage());
        if (connected) {
            connected = false;
            onConnected.accept(false);
        }
        pending.values().forEach(f -> f.completeExceptionally(error));
        pending.clear();
    }

    /** Ends a connection whose message is too long to be OBS's; {@code abort} tells no listener, so this does. */
    private void drop(WebSocket ws) {
        textBuffer.setLength(0);
        textBuffer.trimToSize();
        var error = new IllegalStateException("OBS sent a message of more than " + MAX_MESSAGE_LENGTH + " characters");
        onError(ws, error);
        ws.abort();
    }

    // --- Protocol handling ---

    private void handleMessage(JsonNode msg) throws Exception {
        var op = msg.path("op").asInt(-1);
        var d = msg.path("d");
        switch (op) {
            case OP_HELLO -> identify(d);
            case OP_IDENTIFIED -> {
                connected = true;
                log.info("OBS: connected and authenticated");
                onConnected.accept(true);
            }
            case OP_EVENT -> handleEvent(d);
            case OP_REQUEST_RESPONSE -> {
                var id = d.path("requestId").asString(null);
                var future = id != null ? pending.remove(id) : null;
                if (future != null) {
                    // A rejected request still gets a response, flagged by requestStatus.result=false.
                    var status = d.path("requestStatus");
                    if (status.path("result").asBoolean(true)) {
                        future.complete(d.path("responseData"));
                    } else {
                        future.completeExceptionally(new IllegalStateException(
                                "OBS rejected " + d.path("requestType").asString("") + " (" + status.path("code").asInt(0)
                                        + "): " + status.path("comment").asString("")));
                    }
                }
            }
            default -> log.trace("OBS: unhandled opcode {}", op);
        }
    }

    private void identify(JsonNode hello) throws Exception {
        var msg = mapper.createObjectNode();
        msg.put("op", OP_IDENTIFY);
        var data = msg.putObject("d");
        data.put("rpcVersion", 1);
        data.put("eventSubscriptions", EVENT_SUB_SCENES | EVENT_SUB_INPUTS | EVENT_SUB_OUTPUTS);
        var authNode = hello.path("authentication");
        if (!authNode.isMissingNode() && !authNode.isNull() && password != null && !password.isBlank()) {
            data.put("authentication", computeAuth(password,
                    authNode.path("salt").asString(""),
                    authNode.path("challenge").asString("")));
        }
        send(msg);
    }

    /** Tells {@code listener} when an output of OBS starts, stops, pauses or resumes. */
    public void onOutputChange(java.util.function.BiConsumer<ObsOutput, ObsOutput.State> listener) {
        onOutputChange = listener;
    }

    /** Tells which scene OBS shows when it changes, and when the list of scenes did. */
    public void onSceneChange(Consumer<String> scene, Runnable list) {
        onSceneChange = scene;
        onSceneListChange = list;
    }

    /** Tells an audio source's new volume, 0–100 as {@link #setSourceVolume} takes it. */
    public void onVolumeChange(java.util.function.BiConsumer<String, Integer> listener) {
        onVolumeChange = listener;
    }

    private void handleEvent(JsonNode d) {
        var type = d.path("eventType").asString("");
        var output = switch (type) {
            case "RecordStateChanged" -> ObsOutput.record;
            case "StreamStateChanged" -> ObsOutput.stream;
            case "VirtualcamStateChanged" -> ObsOutput.virtualCam;
            case "ReplayBufferStateChanged" -> ObsOutput.replayBuffer;
            default -> null;
        };
        if (output != null) {
            var data = d.path("eventData");
            // OBS pushes a paused recording as inactive, while GetRecordStatus calls it active: a paused one still runs
            var paused = OUTPUT_PAUSED.equals(data.path("outputState").asString(""));
            onOutputChange.accept(output, new ObsOutput.State(paused || data.path("outputActive").asBoolean(false), paused));
            return;
        }
        var data = d.path("eventData");
        switch (type) {
            case "InputMuteStateChanged" -> onMuteChange.accept(new OBSMuteEvent(data.path("inputName").asString(""), data.path("inputMuted").asBoolean(false)));
            case "InputVolumeChanged" -> onVolumeChange.accept(data.path("inputName").asString(""), volume(data));
            case "CurrentProgramSceneChanged" -> onSceneChange.accept(data.path("sceneName").asString(""));
            case "SceneListChanged", "SceneNameChanged" -> onSceneListChange.run();
            default -> log.trace("OBS: event {} not followed", type);
        }
    }

    private static String computeAuth(String password, String salt, String challenge) throws Exception {
        var md = MessageDigest.getInstance("SHA-256");
        var secret = Base64.getEncoder().encodeToString(
                md.digest((password + salt).getBytes(StandardCharsets.UTF_8)));
        md.reset();
        return Base64.getEncoder().encodeToString(
                md.digest((secret + challenge).getBytes(StandardCharsets.UTF_8)));
    }

    private void send(Object obj) {
        send(obj, null);
    }

    /**
     * Puts one message on the wire once the previous one is there. {@link WebSocket#sendText} accepts a
     * single write at a time and rejects any other with {@code IllegalStateException("Send pending")}
     * without sending it, so messages issued in a burst — the run of commands a turning dial produces,
     * or the connect-time volume sync racing the source-list request — are chained instead of fired off
     * together. Each write is chained on the previous one's <em>outcome</em>, so one failure delays
     * nothing but itself; a failed write fails {@code onFailure}'s request instead of leaving it hanging.
     */
    private void send(Object obj, @Nullable CompletableFuture<?> onFailure) {
        String text;
        try {
            text = mapper.writeValueAsString(obj);
        } catch (Exception e) {
            log.warn("OBS: failed to serialize message", e);
            if (onFailure != null) {
                onFailure.completeExceptionally(e);
            }
            return;
        }
        synchronized (writeLock) {
            var socket = webSocket;
            writeChain = writeChain.handle((ignored, ex) -> null)
                                   .thenCompose(ignored -> socket.sendText(text, true))
                                   .whenComplete((ignored, ex) -> {
                                       if (ex != null) {
                                           log.warn("OBS: failed to send message: {}", ex.getMessage());
                                           if (onFailure != null) {
                                               onFailure.completeExceptionally(ex);
                                           }
                                       }
                                   });
        }
    }

    /**
     * Sends a request and returns a future for its response. The future is bounded by
     * {@link #REQUEST_TIMEOUT_MS} and the pending entry is always removed when it settles (success,
     * error, or timeout), so a non-responding OBS can never grow the {@link #pending} map without
     * bound or leave a recycled request-id hanging.
     */
    CompletableFuture<JsonNode> requestAsync(String type, ObjectNode fields) {
        var id = UUID.randomUUID().toString();
        var msg = mapper.createObjectNode();
        msg.put("op", OP_REQUEST);
        var d = msg.putObject("d");
        d.put("requestType", type);
        d.put("requestId", id);
        if (fields != null) {
            d.set("requestData", fields);
        }
        var future = new CompletableFuture<JsonNode>();
        pending.put(id, future);
        future.whenComplete((resp, ex) -> pending.remove(id));
        send(msg, future);
        return future.orTimeout(REQUEST_TIMEOUT_MS, TimeUnit.MILLISECONDS);
    }

    /** Blocking request used by read operations (called off the control-event thread, from REST/UI). */
    private JsonNode request(String type, ObjectNode fields) throws Exception {
        return requestAsync(type, fields).get(REQUEST_TIMEOUT_MS + 1_000, TimeUnit.MILLISECONDS);
    }

    /**
     * Fire-and-forget request for write operations. These run on the command-dispatcher/HID thread,
     * so they must never block it waiting on OBS — we send and log asynchronously instead.
     */
    private void fireAndForget(String type, ObjectNode fields) {
        requestAsync(type, fields).whenComplete((resp, ex) -> {
            if (ex != null) {
                log.warn("OBS: {} failed: {}", type, ex.getMessage());
            }
        });
    }

    // --- High-level OBS operations ---

    public List<String> getSourcesWithAudio() {
        try {
            var resp = request("GetInputList", null);
            var list = new ArrayList<String>();
            resp.path("inputs").forEach(n -> list.add(n.path("inputName").asString("")));
            return list;
        } catch (Exception e) {
            log.warn("OBS: GetInputList failed: {}", e.getMessage());
            return List.of();
        }
    }

    public Map<String, Boolean> getSourcesWithMuteState() {
        var map = new LinkedHashMap<String, Boolean>();
        for (var source : getSourcesWithAudio()) {
            try {
                var fields = mapper.createObjectNode().put("inputName", source);
                var resp = request("GetInputMute", fields);
                map.put(source, resp.path("inputMuted").asBoolean(false));
            } catch (Exception e) {
                log.trace("OBS: GetInputMute failed for {}: {}", source, e.getMessage());
            }
        }
        return map;
    }

    /** Whether each output of OBS runs now; an output OBS does not report (a replay buffer that is off in its settings) is left out. */
    public Map<ObsOutput, ObsOutput.State> getOutputStates() {
        var states = new java.util.EnumMap<ObsOutput, ObsOutput.State>(ObsOutput.class);
        var requests = Map.of(ObsOutput.record, "GetRecordStatus", ObsOutput.stream, "GetStreamStatus",
                ObsOutput.virtualCam, "GetVirtualCamStatus", ObsOutput.replayBuffer, "GetReplayBufferStatus");
        requests.forEach((output, request) -> {
            try {
                var resp = request(request, null);
                states.put(output, new ObsOutput.State(resp.path("outputActive").asBoolean(false), resp.path("outputPaused").asBoolean(false)));
            } catch (Exception e) {
                log.trace("OBS: {} failed: {}", request, e.getMessage());
            }
        });
        return states;
    }

    /** The scene OBS shows and all its scenes. */
    public record Scenes(@Nullable String current, List<String> all) {
    }

    @Nullable
    public Scenes getSceneState() {
        try {
            var resp = request("GetSceneList", null);
            var list = new ArrayList<String>();
            resp.path("scenes").forEach(n -> list.add(n.path("sceneName").asString("")));
            return new Scenes(resp.path("currentProgramSceneName").asString(null), list);
        } catch (Exception e) {
            log.debug("OBS: GetSceneList failed: {}", e.getMessage());
            return null;
        }
    }

    /** The volume of each audio source, 0–100 as {@link #setSourceVolume} takes it. */
    public Map<String, Integer> getSourceVolumes() {
        var map = new LinkedHashMap<String, Integer>();
        for (var source : getSourcesWithAudio()) {
            try {
                map.put(source, volume(request("GetInputVolume", mapper.createObjectNode().put("inputName", source))));
            } catch (Exception e) {
                log.trace("OBS: GetInputVolume failed for {}: {}", source, e.getMessage());
            }
        }
        return map;
    }

    /** Below its range OBS gives no number, or the lowest it has. */
    private static int volume(JsonNode data) {
        var db = data.path("inputVolumeDb").asDouble(MIN_VOLUME_DB);
        return (int) Math.round(Math.clamp((db - MIN_VOLUME_DB) * 100 / -MIN_VOLUME_DB, 0, 100));
    }

    /** How long a recording or the stream has run, in ms; -1 when it doesn't run or OBS doesn't answer. */
    public long getDuration(ObsOutput output) {
        try {
            var resp = request(output == ObsOutput.record ? "GetRecordStatus" : "GetStreamStatus", null);
            return resp.path("outputActive").asBoolean(false) ? resp.path("outputDuration").asLong(0) : -1;
        } catch (Exception e) {
            log.debug("OBS: no duration of {}: {}", output, e.getMessage());
            return -1;
        }
    }

    public List<String> getScenes() {
        try {
            var resp = request("GetSceneList", null);
            var list = new ArrayList<String>();
            resp.path("scenes").forEach(n -> list.add(n.path("sceneName").asString("")));
            return list;
        } catch (Exception e) {
            log.warn("OBS: GetSceneList failed: {}", e.getMessage());
            return List.of();
        }
    }

    /** vol is 0–100; mapped linearly onto OBS's fader range of -97 dB (silent) to 0 dB (full). */
    public void setSourceVolume(String sourceName, int vol) {
        var fields = mapper.createObjectNode()
                .put("inputName", sourceName)
                .put("inputVolumeDb", Util.map((double) vol, 0, 100, MIN_VOLUME_DB, 0));
        fireAndForget("SetInputVolume", fields);
    }

    public void toggleSourceMute(String sourceName) {
        var fields = mapper.createObjectNode().put("inputName", sourceName);
        fireAndForget("ToggleInputMute", fields);
    }

    public void setSourceMute(String sourceName, boolean mute) {
        var fields = mapper.createObjectNode()
                .put("inputName", sourceName)
                .put("inputMuted", mute);
        fireAndForget("SetInputMute", fields);
    }

    public void setCurrentScene(String sceneName) {
        var fields = mapper.createObjectNode().put("sceneName", sceneName);
        fireAndForget("SetCurrentProgramScene", fields);
    }

    /**
     * Sends a no-payload OBS request (streaming/recording/virtual-cam/replay-buffer toggles, etc.).
     * Fire-and-forget, so it never blocks the command thread.
     */
    public void performAction(String requestType) {
        fireAndForget(requestType, null);
    }
}
