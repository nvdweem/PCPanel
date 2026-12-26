package com.getpcpanel.integration.homeassistant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.getpcpanel.integration.homeassistant.dto.HomeAssistantServer;
import com.getpcpanel.profile.Save;
import com.getpcpanel.profile.SaveService;
import com.getpcpanel.template.TestTemplates;

import io.vertx.core.Vertx;
import io.vertx.core.http.HttpServer;
import io.vertx.core.http.ServerWebSocket;
import io.vertx.core.json.JsonObject;

/** {@link HomeAssistantStates} against a server that speaks Home Assistant's websocket API. */
class HomeAssistantStatesTest {
    private static final String TOKEN = "secret";

    private Vertx vertx;
    private HttpServer server;
    private HomeAssistantStates states;
    private Save save;
    private volatile ServerWebSocket connection;
    private final Map<String, Integer> subscriptions = new ConcurrentHashMap<>();
    private final AtomicInteger logins = new AtomicInteger();

    @BeforeEach
    void setUp() throws Exception {
        subscriptions.clear();
        logins.set(0);
        vertx = Vertx.vertx();
        server = vertx.createHttpServer().webSocketHandler(this::connected).listen(0, "127.0.0.1").toCompletionStage().toCompletableFuture().get(10, TimeUnit.SECONDS);
        save = new Save();
        use(TOKEN);
        var saveService = mock(SaveService.class);
        when(saveService.get()).thenReturn(save);
        var service = new HomeAssistantService();
        service.saveService = saveService;
        service.objectMapper = new ObjectMapper();
        states = new HomeAssistantStates();
        states.saveService = saveService;
        states.objectMapper = service.objectMapper;
        states.service = service;
    }

    @AfterEach
    void tearDown() throws Exception {
        states.stop();
        vertx.close().toCompletionStage().toCompletableFuture().get(10, TimeUnit.SECONDS);
    }

    private void use(String token) {
        save.setHomeAssistantServers(List.of(new HomeAssistantServer("home", "Home", "http://127.0.0.1:" + server.actualPort() + "/", token, true)));
    }

    private void connected(ServerWebSocket ws) {
        assertEquals("/api/websocket", ws.path());
        connection = ws;
        ws.writeTextMessage("{\"type\":\"auth_required\"}");
        ws.textMessageHandler(text -> {
            var message = new JsonObject(text);
            switch (message.getString("type")) {
                case "auth" -> {
                    logins.incrementAndGet();
                    ws.writeTextMessage(TOKEN.equals(message.getString("access_token")) ? "{\"type\":\"auth_ok\"}" : "{\"type\":\"auth_invalid\"}");
                }
                case "subscribe_entities" -> {
                    var entity = message.getJsonArray("entity_ids").getString(0);
                    subscriptions.put(entity, message.getInteger("id"));
                    ws.writeTextMessage("{\"id\":" + message.getInteger("id") + ",\"type\":\"result\",\"success\":true,\"result\":null}");
                    tell(entity, "light.desk".equals(entity) ? "{\"a\":{\"light.desk\":{\"s\":\"on\",\"a\":{\"brightness\":128,\"friendly_name\":\"Desk\"}}}}" : "{\"a\":{}}");
                }
                case "get_states" -> ws.writeTextMessage("{\"id\":" + message.getInteger("id") + ",\"type\":\"result\",\"success\":true,\"result\":["
                                                         + "{\"entity_id\":\"light.desk\",\"state\":\"on\",\"attributes\":{\"friendly_name\":\"Desk\"}},{\"entity_id\":\"sun.sun\",\"state\":\"up\",\"attributes\":{}}]}");
                default -> { }
            }
        });
    }

    private void tell(String entity, String event) {
        connection.writeTextMessage("{\"id\":" + subscriptions.get(entity) + ",\"type\":\"event\",\"event\":" + event + "}");
    }

    private static void eventually(BooleanSupplier condition) throws InterruptedException {
        var deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (!condition.getAsBoolean() && System.nanoTime() < deadline) {
            TimeUnit.MILLISECONDS.sleep(10);
        }
        assertTrue(condition.getAsBoolean());
    }

    @Test
    void followsAnEntity() throws Exception {
        assertNull(states.state(null, "light.desk"), "asking never waits");
        var first = states.await(null, "light.desk", 5_000);
        assertNotNull(first);
        assertEquals(50L, first.percent());

        tell("light.desk", "{\"c\":{\"light.desk\":{\"+\":{\"a\":{\"brightness\":255}}}}}");
        eventually(() -> states.state("home", "light.desk").percent() == 100);
        assertEquals("on", states.state(null, "light.desk").state());

        tell("light.desk", "{\"c\":{\"light.desk\":{\"+\":{\"s\":\"off\"},\"-\":{\"a\":[\"brightness\"]}}}}");
        eventually(() -> !states.state(null, "light.desk").on());
        assertEquals("Desk", states.state(null, "light.desk").attributes().get("friendly_name"));

        tell("light.desk", "{\"r\":[\"light.desk\"]}");
        eventually(() -> states.state(null, "light.desk") == null);
    }

    @Test
    void anUnknownEntityIsAnsweredToo() {
        assertNull(states.state(null, "light.none"));
        assertTrue(states.awaitAsked(5_000));
        assertNull(states.state(null, "light.none"));
    }

    @Test
    void comesBackAfterTheConnectionIsLost() throws Exception {
        states.await(null, "light.desk", 5_000);
        connection.close();
        eventually(() -> states.state(null, "light.desk") == null);
        eventually(() -> states.state(null, "light.desk") != null);
        assertEquals(2, logins.get());
    }

    @Test
    void aRefusedTokenIsTriedOnceUntilTheSettingsChange() throws Exception {
        use("wrong");
        states.service.onSave(null);
        states.state(null, "light.desk");
        eventually(() -> logins.get() == 1);
        TimeUnit.MILLISECONDS.sleep(2_500);
        states.state(null, "light.desk");
        assertEquals(1, logins.get());

        use(TOKEN);
        states.service.onSave(null);
        states.onSave(null);
        assertNotNull(states.await(null, "light.desk", 5_000));
    }

    @Test
    void templatesReadEntities() {
        states.await(null, "light.desk", 5_000);
        var ha = Map.<String, Object>of("ha", new HomeAssistantTemplateNamespace.Root(states.saveService, states));

        assertEquals("on true 50 Desk 128", TestTemplates.render("{{ ha.entity.get('light.desk').state }} {{ ha.entity.get('light.desk').on }} {{ ha.server.home.entity.get('light.desk').percent }} "
                                                                  + "{{ ha.entity.get('light.desk').name }} {{ ha.entity.get('light.desk').attribute.brightness }}", ha));
        assertEquals("", TestTemplates.render("{{ ha.entity.get('light.none').state }}", ha));
        assertEquals("off", TestTemplates.render("{{ ha.entity.get('light.none').on || ha.entity.get('light.desk').percent > 60 ? 'on' : 'off' }}", ha));
    }

    @Test
    void listsTheEntitiesWithoutFollowingThem() {
        var namespace = new HomeAssistantTemplateNamespace();
        namespace.saveService = states.saveService;
        namespace.states = states;
        namespace.prepare(List.of("ha", "entity"));

        assertEquals(List.of("Desk", "sun.sun"), new HomeAssistantTemplateNamespace.Root(states.saveService, states).getEntity().values().stream().map(Object::toString).toList());
        assertTrue(subscriptions.isEmpty());
    }
}
