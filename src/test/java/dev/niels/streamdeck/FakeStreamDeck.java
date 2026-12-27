package dev.niels.streamdeck;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.PipedInputStream;
import java.io.PipedOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Function;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/** Answers like {@code streamdeck-mcp.exe} does (replies recorded from Stream Deck 8.0), over in-memory pipes. */
public class FakeStreamDeck {
    public static final String TWO_ACTIONS = """
            {"structuredContent":{"actions":[
             {"col":1,"controller":"Keypad","id":"b","row":0,"title":"Mic\\nuit","type_name":"Toggle Mute"},
             {"col":0,"controller":"Keypad","id":"a","row":0,"title":"","type_name":"Toggle Mute","current_state":1,"state_count":2,"states":[{"index":0,"name":"Off"},{"index":1}]},
             {"col":0,"controller":"Encoder","id":"c","row":1,"title":"","type_name":"Volume Dial"}]}}""";
    /** A 1 x 1 picture for action a, none for action b. */
    public static final String PICTURE = "data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNk+M9QDwADhgGAWjR9awAAAABJRU5ErkJggg==";
    private static final String PICTURES = "{\"resources\":[{\"uri\":\"executable-actions://b\",\"name\":\"Mic\"},"
            + "{\"uri\":\"executable-actions://a\",\"icons\":[{\"mimeType\":\"image/png\",\"src\":\"" + PICTURE + "\"}]}]}";
    public static final String NO_ACTIONS = "{\"structuredContent\":{\"actions\":[]}}";
    public static final String OK = "{\"structuredContent\":{\"status\":\"ok\"}}";

    /** The tools called after the session started, as {@code name} or {@code name:id}. */
    public final List<String> calls = new CopyOnWriteArrayList<>();
    /** Whether the MCP Deck is on, which decides whether the tool to press an action is offered. */
    public volatile boolean deckOn = true;
    private final PipedInputStream requests = new PipedInputStream(1 << 16);
    private final PipedInputStream responses = new PipedInputStream(1 << 16);
    private final OutputStream toServer;
    private final OutputStream toClient;
    private final ObjectMapper mapper = JsonMapper.builderWithJackson2Defaults().build();

    /** {@code tool} gives the JSON result for a tool call, or null to leave it unanswered. */
    public FakeStreamDeck(Function<String, String> tool) throws IOException {
        toServer = new PipedOutputStream(requests);
        toClient = new PipedOutputStream(responses);
        var thread = new Thread(() -> serve(tool), "fake-stream-deck");
        thread.setDaemon(true);
        thread.start();
    }

    public static String error(String text) {
        return "{\"isError\":true,\"content\":[{\"type\":\"text\",\"text\":\"" + text + "\"}]}";
    }

    public InputStream responses() {
        return responses;
    }

    public OutputStream requests() {
        return toServer;
    }

    private void serve(Function<String, String> tool) {
        try (var in = new BufferedReader(new InputStreamReader(requests, StandardCharsets.UTF_8)); toClient) {
            for (var line = in.readLine(); line != null; line = in.readLine()) {
                var message = mapper.readTree(line);
                if (!message.has("id")) {
                    continue;
                }
                write("{\"jsonrpc\":\"2.0\",\"method\":\"notifications/tools/list_changed\"}");
                var result = answer(message, tool);
                if (result != null) {
                    write("{\"jsonrpc\":\"2.0\",\"id\":" + message.path("id") + ",\"result\":" + result.replace("\n", " ") + "}");
                }
            }
        } catch (IOException e) {
            // The client went away.
        }
    }

    private String answer(JsonNode message, Function<String, String> tool) {
        if ("initialize".equals(message.path("method").asString(""))) {
            return "{}";
        }
        if ("resources/list".equals(message.path("method").asString(""))) {
            return PICTURES;
        }
        if ("tools/list".equals(message.path("method").asString(""))) {
            return "{\"tools\":[{\"name\":\"action_list_executable\"}" + (deckOn ? ",{\"name\":\"action_execute\"}" : "") + "]}";
        }
        var name = message.path("params").path("name").asString("");
        if ("generation_start".equals(name)) {
            return "{\"structuredContent\":{\"generation_id\":\"g1\"}}";
        }
        var arguments = message.path("params").path("arguments");
        if (!"g1".equals(arguments.path("generation_id").asString(""))) {
            return error("error: unknown_generation_id");
        }
        calls.add(arguments.has("id") ? name + ":" + arguments.path("id").asString("") : name);
        return tool.apply(name);
    }

    private void write(String line) throws IOException {
        toClient.write((line + "\n").getBytes(StandardCharsets.UTF_8));
        toClient.flush();
    }
}
