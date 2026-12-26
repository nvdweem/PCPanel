package com.getpcpanel.integration.homeassistant;

import java.net.URI;
import java.net.http.WebSocket;
import java.time.Duration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.function.LongSupplier;

import javax.annotation.Nullable;

import org.apache.commons.lang3.StringUtils;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.getpcpanel.integration.homeassistant.dto.HomeAssistantServer;
import com.getpcpanel.util.SharedHttpClient;

import lombok.extern.log4j.Log4j2;

/**
 * One websocket connection to a Home Assistant server, over which it tells the state of the entities asked for, and
 * every change of them.
 *
 * @see <a href="https://developers.home-assistant.io/docs/api/websocket/">Home Assistant websocket API</a>
 */
@Log4j2
class HomeAssistantSocket implements WebSocket.Listener {
    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(5);

    /** Told what comes in, on the connection's own thread. */
    interface Listener {
        void ready();

        /** The state of {@code entity}; null when there is no such entity (any more). */
        void state(String entity, @Nullable HaState state);

        /** Every entity there is, by id, with the name people gave it. */
        void entities(Map<String, String> names);

        /** The connection ended, or never came about; {@code refused} when the server did not take the token. */
        void closed(boolean refused);
    }

    /** Opens the websocket itself. */
    interface Connector {
        CompletableFuture<WebSocket> open(URI address, WebSocket.Listener listener);
    }

    private final HomeAssistantServer server;
    private final ObjectMapper mapper;
    private final Connector connector;
    private final LongSupplier clock;
    private final Listener listener;
    private final StringBuilder text = new StringBuilder();
    private final Map<String, HaState> states = new HashMap<>();
    private final Map<Integer, String> subscriptions = new HashMap<>();
    private final Set<Integer> lists = new HashSet<>();
    @Nullable private WebSocket socket;
    private CompletableFuture<?> sending = CompletableFuture.completedFuture(null);
    private int lastId;
    private boolean closed;
    private volatile long heardAt;

    HomeAssistantSocket(HomeAssistantServer server, ObjectMapper mapper, Connector connector, LongSupplier clock, Listener listener) {
        this.server = server;
        this.mapper = mapper;
        this.connector = connector;
        this.clock = clock;
        this.listener = listener;
        heardAt = clock.getAsLong();
    }

    static CompletableFuture<WebSocket> open(URI address, WebSocket.Listener listener) {
        return SharedHttpClient.get().newWebSocketBuilder().connectTimeout(CONNECT_TIMEOUT).buildAsync(address, listener);
    }

    void connect() {
        try {
            connector.open(address(server.url()), this).whenComplete((ws, failure) -> {
                if (failure != null) {
                    log.debug("No connection for the states of Home Assistant '{}': {}", server.name(), failure.getMessage());
                    end(false);
                }
            });
        } catch (IllegalArgumentException e) {
            log.debug("The address of Home Assistant '{}' can't be used: {}", server.name(), e.getMessage());
            end(false);
        }
    }

    static URI address(@Nullable String url) {
        var base = StringUtils.stripEnd(StringUtils.trimToEmpty(url), "/");
        return URI.create(base.replaceFirst("^(?i)http", "ws") + "/api/websocket");
    }

    /** Asks for the state of {@code entity} now and on every change; answers the number to {@link #unsubscribe} with. */
    synchronized int subscribe(String entity) {
        var message = mapper.createObjectNode().put("type", "subscribe_entities");
        message.putArray("entity_ids").add(entity);
        subscriptions.put(lastId + 1, entity);
        return send(message);
    }

    synchronized void unsubscribe(int subscription) {
        states.remove(subscriptions.remove(subscription));
        send(mapper.createObjectNode().put("type", "unsubscribe_events").put("subscription", subscription));
    }

    synchronized void askEntities() {
        lists.add(lastId + 1);
        send(mapper.createObjectNode().put("type", "get_states"));
    }

    void ping() {
        send(mapper.createObjectNode().put("type", "ping"));
    }

    /** How long nothing came in. */
    long silentMillis(long now) {
        return now - heardAt;
    }

    void close() {
        WebSocket open;
        synchronized (this) {
            open = socket;
        }
        if (open != null) {
            open.abort();
        }
        end(false);
    }

    private synchronized int send(ObjectNode message) {
        message.put("id", ++lastId);
        write(message);
        return lastId;
    }

    /** One after the other, as the client refuses a message while another is on its way. */
    private synchronized void write(ObjectNode message) {
        var open = socket;
        if (open != null && !closed) {
            sending = sending.handle((r, e) -> null).thenCompose(r -> open.sendText(message.toString(), true));
        }
    }

    @Override
    public void onOpen(WebSocket ws) {
        synchronized (this) {
            if (closed) {
                ws.abort();
                return;
            }
            socket = ws;
        }
        ws.request(1);
    }

    @Override
    @Nullable
    public CompletionStage<?> onText(WebSocket ws, CharSequence data, boolean last) {
        heardAt = clock.getAsLong();
        text.append(data);
        if (last) {
            var message = text.toString();
            text.setLength(0);
            try {
                handle(mapper.readTree(message));
            } catch (JsonProcessingException | RuntimeException e) {
                log.warn("Unable to read what Home Assistant sent: {}", e.getMessage());
            }
        }
        ws.request(1);
        return null;
    }

    @Override
    @Nullable
    public CompletionStage<?> onClose(WebSocket ws, int statusCode, String reason) {
        end(false);
        return null;
    }

    @Override
    public void onError(WebSocket ws, Throwable error) {
        log.debug("The connection for the states of Home Assistant '{}' broke: {}", server.name(), error.getMessage());
        end(false);
    }

    private void end(boolean refused) {
        synchronized (this) {
            if (closed) {
                return;
            }
            closed = true;
        }
        listener.closed(refused);
    }

    private void handle(JsonNode message) {
        switch (message.path("type").asText()) {
            case "auth_required" -> write(mapper.createObjectNode().put("type", "auth").put("access_token", StringUtils.trimToEmpty(server.token())));
            case "auth_ok" -> listener.ready();
            case "auth_invalid" -> end(true);
            case "event" -> event(message.path("id").asInt(), message.path("event"));
            case "result" -> result(message);
            default -> { }
        }
    }

    private void result(JsonNode message) {
        boolean list;
        synchronized (this) {
            list = lists.remove(message.path("id").asInt());
        }
        if (list && message.path("success").asBoolean()) {
            var names = new LinkedHashMap<String, String>();
            message.path("result").forEach(e -> {
                var id = e.path("entity_id").asText();
                names.put(id, e.path("attributes").path("friendly_name").asText(id));
            });
            listener.entities(names);
        } else if (!message.path("success").asBoolean(true)) {
            log.warn("Home Assistant '{}' refused a question: {}", server.name(), message.path("error").path("message").asText());
        }
    }

    /** {@code a}: whole states, {@code c}: what changed of a state ({@code +}) and which attributes went ({@code -}), {@code r}: entities that went. */
    private void event(int subscription, JsonNode event) {
        String asked;
        synchronized (this) {
            asked = subscriptions.get(subscription);
        }
        if (asked != null && event.has("a") && !event.path("a").has(asked)) {
            tell(asked, null); // the first answer leaves out an entity that doesn't exist
        }
        event.path("a").fields().forEachRemaining(e -> tell(e.getKey(), new HaState(e.getValue().path("s").asText(), attributes(e.getValue().path("a")))));
        event.path("c").fields().forEachRemaining(e -> {
            HaState before;
            synchronized (this) {
                before = states.get(e.getKey());
            }
            if (before != null) {
                var attributes = new HashMap<>(before.attributes());
                e.getValue().path("-").path("a").forEach(gone -> attributes.remove(gone.asText()));
                attributes.putAll(attributes(e.getValue().path("+").path("a")));
                tell(e.getKey(), new HaState(e.getValue().path("+").path("s").asText(before.state()), attributes));
            }
        });
        event.path("r").forEach(gone -> tell(gone.asText(), null));
    }

    private void tell(String entity, @Nullable HaState state) {
        synchronized (this) {
            states.put(entity, state);
        }
        listener.state(entity, state);
    }

    private Map<String, Object> attributes(JsonNode node) {
        return node.isObject() ? mapper.convertValue(node, new TypeReference<HashMap<String, Object>>() { }) : Map.of();
    }
}
