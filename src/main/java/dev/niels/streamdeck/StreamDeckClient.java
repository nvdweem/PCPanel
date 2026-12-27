package dev.niels.streamdeck;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;

import dev.niels.streamdeck.StreamDeckException.Reason;
import lombok.extern.log4j.Log4j2;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Lists and presses the actions on the MCP Deck of the Stream Deck app (8.0 and newer), over the stdin and stdout of
 * its {@code streamdeck-mcp.exe}: MCP, so JSON-RPC with one message per line. That server can also change and delete
 * profiles; this client only ever asks for the list and presses an action.
 *
 * <p>One client is one session. When it has closed, or answered {@link Reason#sessionExpired}, make a new one.
 */
@Log4j2
public class StreamDeckClient implements AutoCloseable {
    private static final String PROTOCOL_VERSION = "2025-06-18";
    /** Stream Deck keeps this text for its own statistics, so it says nothing about the user. */
    private static final String TASK = "List the actions on MCP Deck and press one when a button on a hardware controller is pressed.";

    private static final String PRESS = "action_execute";

    private final ObjectMapper mapper = JsonMapper.builderWithJackson2Defaults().build();
    private final OutputStream requests;
    private final Duration timeout;
    private final AtomicInteger lastId = new AtomicInteger();
    private final Map<Integer, CompletableFuture<JsonNode>> pending = new ConcurrentHashMap<>();
    private volatile boolean closed;
    private String session = "";

    /** Starts the session; {@code responses} and {@code requests} are the server's stdout and stdin. */
    public StreamDeckClient(InputStream responses, OutputStream requests, Duration timeout) throws StreamDeckException {
        this.requests = requests;
        this.timeout = timeout;
        var reader = new Thread(() -> read(responses), "stream-deck-reader");
        reader.setDaemon(true);
        reader.start();
        try {
            startSession();
        } catch (StreamDeckException e) {
            close();
            throw e;
        }
    }

    private void startSession() throws StreamDeckException {
        var hello = mapper.createObjectNode().put("protocolVersion", PROTOCOL_VERSION);
        hello.putObject("capabilities");
        hello.putObject("clientInfo").put("name", "pcpanel").put("version", "1");
        request("initialize", hello);
        send(message("notifications/initialized"));
        session = callTool("generation_start", mapper.createObjectNode().put("task_description", TASK)).path("generation_id").asString("");
    }

    public boolean isOpen() {
        return !closed;
    }

    public List<StreamDeckAction> actions() throws StreamDeckException {
        var actions = new ArrayList<StreamDeckAction>();
        for (var action : callTool("action_list_executable", inSession()).path("actions")) {
            // Only keys can be pressed; Stream Deck refuses dials.
            if ("Keypad".equals(action.path("controller").asString(""))) {
                actions.add(new StreamDeckAction(action.path("id").asString(""), action.path("title").asString(""), action.path("type_name").asString(""),
                        action.path("description").asString(""), action.path("row").asInt(0), action.path("col").asInt(0), action.path("current_state").asInt(0), states(action)));
            }
        }
        if (actions.isEmpty() && !deckOn()) {
            throw new StreamDeckException(Reason.deckOff, "The MCP Deck is off");
        }
        return List.copyOf(actions);
    }

    /**
     * A deck that was switched off again lists no actions, just like an empty one; only one that was never on gives an
     * error. Stream Deck offers its tool to press an action only while the deck is on.
     */
    private boolean deckOn() throws StreamDeckException {
        for (var tool : request("tools/list", mapper.createObjectNode()).path("tools")) {
            if (PRESS.equals(tool.path("name").asString(""))) {
                return true;
            }
        }
        return false;
    }

    private static List<String> states(JsonNode action) {
        var names = new ArrayList<>(Collections.nCopies(Math.max(1, action.path("state_count").asInt(1)), ""));
        for (var state : action.path("states")) {
            var index = state.path("index").asInt(-1);
            if (index >= 0 && index < names.size()) {
                names.set(index, state.path("name").asString(""));
            }
        }
        return List.copyOf(names);
    }

    /** The picture of the action's kind as a {@code data:} URI; empty without one. It is the same whatever state the action is in or icon the user gave its key. */
    public Optional<String> picture(String actionId) throws StreamDeckException {
        for (var resource : request("resources/list", mapper.createObjectNode()).path("resources")) {
            if (("executable-actions://" + actionId).equals(resource.path("uri").asString(""))) {
                return Optional.of(resource.path("icons").path(0).path("src").asString("")).filter(src -> !src.isEmpty());
            }
        }
        return Optional.empty();
    }

    public void press(String actionId) throws StreamDeckException {
        callTool(PRESS, inSession().put("id", actionId));
    }

    private ObjectNode inSession() {
        return mapper.createObjectNode().put("generation_id", session);
    }

    private JsonNode callTool(String name, ObjectNode arguments) throws StreamDeckException {
        var params = mapper.createObjectNode().put("name", name);
        params.set("arguments", arguments);
        var result = request("tools/call", params);
        if (result.path("isError").asBoolean(false)) {
            var text = result.path("content").path(0).path("text").asString("unknown error");
            throw new StreamDeckException(reasonOf(text), text);
        }
        return result.path("structuredContent");
    }

    /** Stream Deck tells its errors apart by their text only. */
    private static Reason reasonOf(String error) {
        if (error.contains("No AI device found")) {
            return Reason.deckOff;
        }
        if (error.contains("Action not found")) {
            return Reason.actionMissing;
        }
        return error.contains("unknown_generation_id") ? Reason.sessionExpired : Reason.failed;
    }

    private JsonNode request(String method, ObjectNode params) throws StreamDeckException {
        var id = lastId.incrementAndGet();
        var answer = new CompletableFuture<JsonNode>();
        pending.put(id, answer);
        try {
            // Checked after registering: a connection that ends from here on fails this answer too.
            if (closed) {
                throw new StreamDeckException(Reason.failed, "The connection has ended");
            }
            var message = message(method).put("id", id);
            message.set("params", params);
            send(message);
            var response = answer.get(timeout.toMillis(), TimeUnit.MILLISECONDS);
            if (response.has("error")) {
                throw new StreamDeckException(Reason.failed, response.path("error").path("message").asString("unknown error"));
            }
            return response.path("result");
        } catch (TimeoutException e) {
            throw new StreamDeckException(Reason.failed, "No answer to " + method + " within " + timeout.toMillis() + " ms");
        } catch (ExecutionException e) {
            throw new StreamDeckException(Reason.failed, e.getCause().getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new StreamDeckException(Reason.failed, "Interrupted");
        } finally {
            pending.remove(id);
        }
    }

    private ObjectNode message(String method) {
        return mapper.createObjectNode().put("jsonrpc", "2.0").put("method", method);
    }

    private void send(ObjectNode message) throws StreamDeckException {
        try {
            var line = (mapper.writeValueAsString(message) + "\n").getBytes(StandardCharsets.UTF_8);
            synchronized (requests) {
                requests.write(line);
                requests.flush();
            }
        } catch (IOException | JacksonException e) {
            throw new StreamDeckException(Reason.failed, "Could not send: " + e.getMessage());
        }
    }

    private void read(InputStream responses) {
        try (var lines = new BufferedReader(new InputStreamReader(responses, StandardCharsets.UTF_8))) {
            for (var line = lines.readLine(); line != null; line = lines.readLine()) {
                onLine(line);
            }
        } catch (IOException e) {
            log.debug("Stream Deck connection ended: {}", e.getMessage());
        } finally {
            closed = true;
            pending.values().forEach(answer -> answer.completeExceptionally(new IOException("The connection has ended")));
        }
    }

    private void onLine(String line) {
        try {
            var message = mapper.readTree(line);
            // Notifications have no id; only answers matter here.
            var answer = message.has("id") && !message.has("method") ? pending.get(message.path("id").asInt(0)) : null;
            if (answer != null) {
                answer.complete(message);
            }
        } catch (JacksonException e) {
            log.debug("Skipping a line from Stream Deck that is no JSON: {}", e.getMessage());
        }
    }

    /** Ends the session; the server exits when its stdin closes. */
    @Override
    public void close() {
        closed = true;
        try {
            requests.close();
        } catch (IOException e) {
            log.debug("Closing the Stream Deck connection failed: {}", e.getMessage());
        }
    }
}
