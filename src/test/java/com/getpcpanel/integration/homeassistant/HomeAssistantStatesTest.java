package com.getpcpanel.integration.homeassistant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.net.URI;
import java.net.http.WebSocket;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import com.getpcpanel.integration.IntegrationStateChanged.Source;
import com.getpcpanel.integration.StateChangedEvent;
import com.getpcpanel.integration.homeassistant.dto.HomeAssistantServer;
import com.getpcpanel.profile.Save;
import com.getpcpanel.profile.SaveService;
import com.getpcpanel.template.TestTemplates;

import io.vertx.core.Vertx;
import io.vertx.core.json.JsonObject;
import jakarta.enterprise.event.Event;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/**
 * {@link HomeAssistantStates} against a server that speaks Home Assistant's websocket API. The server answers within the
 * call, the worker runs on the test's own thread and the test moves the clock, so nothing here waits.
 */
class HomeAssistantStatesTest {
    private static final String TOKEN = "secret";

    private HomeAssistantStates states;
    private Save save;
    private WebSocket.Listener connection;
    private WebSocket socket;
    private Map<String, Integer> subscriptions;
    private int logins;
    private long now;
    private Queue<Runnable> work;
    private boolean working;
    /** The worker leaves its work until {@link #work()}. */
    private boolean busy;
    private Runnable tick;
    private List<StateChangedEvent> told;

    @BeforeEach
    void setUp() {
        subscriptions = new HashMap<>();
        logins = 0;
        now = 1_000_000;
        work = new ArrayDeque<>();
        working = false;
        busy = false;
        tick = null;
        save = new Save();
        use("http://127.0.0.1:8123/", TOKEN);
        states = new HomeAssistantStates() {
            @Override
            ScheduledExecutorService newWorker() {
                return worker();
            }
        };
        wire(states);
        states.clock = () -> now;
        states.connector = this::connect;
    }

    private void wire(HomeAssistantStates target) {
        var saveService = mock(SaveService.class);
        when(saveService.get()).thenReturn(save);
        var service = new HomeAssistantService();
        service.saveService = saveService;
        service.objectMapper = JsonMapper.builderWithJackson2Defaults().build();
        target.saveService = saveService;
        target.objectMapper = service.objectMapper;
        target.service = service;
        told = new ArrayList<>();
        @SuppressWarnings("unchecked")
        Event<StateChangedEvent> changed = mock(Event.class);
        doAnswer(call -> told.add(call.getArgument(0))).when(changed).fire(any());
        target.changed = changed;
    }

    private void use(String url, String token) {
        save.setHomeAssistantServers(List.of(new HomeAssistantServer("home", "Home", url, token, true)));
    }

    /** One piece of work after the other, as on a thread of its own. */
    private ScheduledExecutorService worker() {
        var worker = mock(ScheduledExecutorService.class);
        doAnswer(call -> {
            work.add(call.getArgument(0));
            if (!busy) {
                work();
            }
            return null;
        }).when(worker).execute(any());
        doAnswer(call -> {
            tick = call.getArgument(0);
            return mock(ScheduledFuture.class);
        }).when(worker).scheduleWithFixedDelay(any(), anyLong(), anyLong(), any());
        return worker;
    }

    private void work() {
        if (working) {
            return;
        }
        working = true;
        while (!work.isEmpty()) {
            work.remove().run();
        }
        working = false;
    }

    private void pass(long millis) {
        now += millis;
        tick.run();
    }

    private CompletableFuture<WebSocket> connect(URI address, WebSocket.Listener listener) {
        assertEquals("ws://127.0.0.1:8123/api/websocket", address.toString());
        connection = listener;
        socket = mock(WebSocket.class);
        when(socket.sendText(any(), anyBoolean())).thenAnswer(call -> {
            answer(call.getArgument(0).toString());
            return CompletableFuture.completedFuture(socket);
        });
        listener.onOpen(socket);
        say("{\"type\":\"auth_required\"}");
        return CompletableFuture.completedFuture(socket);
    }

    private void say(String message) {
        connection.onText(socket, message, true);
    }

    private void answer(String text) {
        var message = new JsonObject(text);
        switch (message.getString("type")) {
            case "auth" -> {
                logins++;
                say(TOKEN.equals(message.getString("access_token")) ? "{\"type\":\"auth_ok\"}" : "{\"type\":\"auth_invalid\"}");
            }
            case "subscribe_entities" -> {
                var entity = message.getJsonArray("entity_ids").getString(0);
                subscriptions.put(entity, message.getInteger("id"));
                say("{\"id\":" + message.getInteger("id") + ",\"type\":\"result\",\"success\":true,\"result\":null}");
                tell(entity, "light.desk".equals(entity) ? "{\"a\":{\"light.desk\":{\"s\":\"on\",\"a\":{\"brightness\":128,\"friendly_name\":\"Desk\"}}}}" : "{\"a\":{}}");
            }
            case "get_states" -> say("{\"id\":" + message.getInteger("id") + ",\"type\":\"result\",\"success\":true,\"result\":["
                                     + "{\"entity_id\":\"light.desk\",\"state\":\"on\",\"attributes\":{\"friendly_name\":\"Desk\"}},{\"entity_id\":\"sun.sun\",\"state\":\"up\",\"attributes\":{}}]}");
            default -> { }
        }
    }

    private void tell(String entity, String event) {
        say("{\"id\":" + subscriptions.get(entity) + ",\"type\":\"event\",\"event\":" + event + "}");
    }

    @Test
    void followsAnEntity() {
        busy = true;
        assertNull(states.state(null, "light.desk"), "asking never waits");
        work();
        assertEquals(50L, states.state(null, "light.desk").percent());

        tell("light.desk", "{\"c\":{\"light.desk\":{\"+\":{\"a\":{\"brightness\":255}}}}}");
        assertEquals(100L, states.state("home", "light.desk").percent());
        assertEquals("on", states.state(null, "light.desk").state());

        tell("light.desk", "{\"c\":{\"light.desk\":{\"+\":{\"s\":\"off\"},\"-\":{\"a\":[\"brightness\"]}}}}");
        assertEquals("off", states.state(null, "light.desk").state());
        assertEquals(Map.of("friendly_name", "Desk"), states.state(null, "light.desk").attributes());

        tell("light.desk", "{\"r\":[\"light.desk\"]}");
        assertNull(states.state(null, "light.desk"));
    }

    @Test
    void anUnknownEntityIsAnsweredToo() {
        busy = true;
        assertNull(states.state(null, "light.none"));
        assertFalse(states.awaitAsked(0), "not answered yet");
        var asking = Thread.currentThread();
        var answered = new Thread(() -> {
            while (asking.getState() != Thread.State.TIMED_WAITING) {
                Thread.onSpinWait(); // what is answered before the wait isn't waited for
            }
            work();
        });
        answered.start();
        assertTrue(states.awaitAsked(Long.MAX_VALUE / 2));
        assertNull(states.state(null, "light.none"));
    }

    @Test
    void comesBackAfterTheConnectionIsLost() {
        assertNotNull(states.state(null, "light.desk"));
        connection.onClose(socket, WebSocket.NORMAL_CLOSURE, "");
        assertNull(states.state(null, "light.desk"));

        pass(999);
        assertEquals(1, logins, "not right away");
        pass(1);
        assertNotNull(states.state(null, "light.desk"));
        assertEquals(2, logins);
    }

    @Test
    void anEntityNothingAsksForAnyMoreIsLetGo() {
        states.state(null, "light.desk");
        pass(HomeAssistantStates.KEEP_MS);
        assertEquals(1, logins);
        pass(1);
        assertNotNull(states.state(null, "light.desk"), "asked for anew");
        assertEquals(2, logins, "the connection was closed meanwhile");
    }

    @Test
    void aRefusedTokenIsTriedOnceUntilTheSettingsChange() {
        use("http://127.0.0.1:8123/", "wrong");
        states.service.onSave(null);
        states.state(null, "light.desk");
        assertEquals(1, logins);
        for (var i = 0; i < 50; i++) {
            pass(5_000);
            states.state(null, "light.desk");
        }
        assertEquals(1, logins);

        use("http://127.0.0.1:8123/", TOKEN);
        states.service.onSave(null);
        states.onSave(null);
        assertNotNull(states.state(null, "light.desk"));
    }

    @Test
    void templatesReadEntities() {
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

    /** Over a real connection. It goes on the moment the server hears the question, however long that takes; the limit only ends a test that hangs. */
    @Test
    @Timeout(300)
    void asksOverAWebsocket() throws Exception {
        var asked = new CountDownLatch(1);
        var vertx = Vertx.vertx();
        var overNetwork = new HomeAssistantStates();
        try {
            var server = vertx.createHttpServer().webSocketHandler(ws -> {
                ws.writeTextMessage("{\"type\":\"auth_required\"}");
                ws.textMessageHandler(text -> {
                    switch (new JsonObject(text).getString("type")) {
                        case "auth" -> ws.writeTextMessage("{\"type\":\"auth_ok\"}");
                        case "subscribe_entities" -> asked.countDown();
                        default -> { }
                    }
                });
            }).listen(0, "127.0.0.1").toCompletionStage().toCompletableFuture().get();
            use("http://127.0.0.1:" + server.actualPort() + "/", TOKEN);
            wire(overNetwork);
            overNetwork.state(null, "light.desk");
            asked.await();
        } finally {
            overNetwork.stop();
            vertx.close().toCompletionStage().toCompletableFuture().get();
        }
    }

    @Test
    void onlyAStateThatDiffersIsTold() {
        var changed = new StateChangedEvent(Source.homeAssistant);
        states.state(null, "light.desk");
        assertEquals(List.of(changed), told, "the first answer");

        tell("light.desk", "{\"c\":{\"light.desk\":{\"+\":{\"a\":{\"brightness\":255}}}}}");
        assertEquals(2, told.size());
        tell("light.desk", "{\"c\":{\"light.desk\":{\"+\":{\"a\":{\"brightness\":255}}}}}");
        assertEquals(2, told.size(), "the same again");
    }

    @Test
    void aLostConnectionIsToldWhenAStateWasKnown() {
        states.state(null, "light.desk");
        told.clear();
        connection.onClose(socket, WebSocket.NORMAL_CLOSURE, "");
        assertEquals(1, told.size());

        states = null;
        setUp();
        states.state(null, "light.none");
        connection.onClose(socket, WebSocket.NORMAL_CLOSURE, "");
        assertEquals(List.of(), told, "an entity without a state reads the same");
    }
}
