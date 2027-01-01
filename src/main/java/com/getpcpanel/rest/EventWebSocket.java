package com.getpcpanel.rest;

import java.time.Duration;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArraySet;
import java.util.function.Supplier;

import org.eclipse.microprofile.config.inject.ConfigProperty;

import com.getpcpanel.agent.AgentRequests;
import com.getpcpanel.device.DeviceHolder;
import com.getpcpanel.device.feedback.UiOpenEvent;
import com.getpcpanel.profile.SaveService;
import com.getpcpanel.rest.auth.SessionAuthFilter;
import com.getpcpanel.rest.auth.SessionTokenService;
import com.getpcpanel.rest.model.ws.WsAgentRequestsEvent;
import com.getpcpanel.rest.model.ws.WsDeviceConnectedEvent;
import com.getpcpanel.util.app.AppShutdownState;

import io.quarkus.websockets.next.OnClose;
import io.quarkus.websockets.next.OnOpen;
import io.quarkus.websockets.next.WebSocket;
import io.quarkus.websockets.next.WebSocketConnection;
import io.smallrye.mutiny.TimeoutException;
import jakarta.enterprise.event.Event;
import jakarta.inject.Inject;
import lombok.extern.log4j.Log4j2;
import tools.jackson.databind.ObjectMapper;

@Log4j2
@WebSocket(path = "/ws/events")
public class EventWebSocket {
    private static final CopyOnWriteArraySet<WebSocketConnection> connections = new CopyOnWriteArraySet<>();
    /** Those of them that have the opening state, and so get what is broadcast. */
    private static final Set<WebSocketConnection> greeted = ConcurrentHashMap.newKeySet();
    private static final Duration UI_CLOSED_GC_DELAY = Duration.ofSeconds(5);

    @Inject ObjectMapper objectMapper;
    @Inject DeviceHolder deviceHolder;
    @Inject SaveService saveService;
    @Inject EventBroadcaster eventBroadcaster;
    @Inject LocalHttpGuard localHttpGuard;
    @Inject SessionTokenService sessionTokens;
    @Inject AgentRequests agentRequests;
    @Inject WebSocketBroadcastQueue broadcastQueue;
    @Inject Event<UiOpenEvent> uiOpen;
    private boolean reportedOpen;

    @ConfigProperty(name = "pcpanel.http.require-session", defaultValue = "true")
    boolean requireSession;

    @OnOpen
    public void onOpen(WebSocketConnection connection) {
        if (AppShutdownState.isShuttingDown()) {
            log.debug("Ignoring websocket connection {} because shutdown is in progress", connection.id());
            return;
        }
        var handshake = connection.handshakeRequest();
        if (!localHttpGuard.allowed(handshake.header("Host"), handshake.header("Origin"))) {
            log.debug("Rejecting non-local websocket connection {} (Host={}, Origin={})", connection.id(), handshake.header("Host"), handshake.header("Origin"));
            connection.closeAndAwait();
            return;
        }
        // Second layer, mirroring the REST session filter: the browser auto-sends the session cookie on
        // the WS handshake, so an unauthenticated local process cannot open the event socket either.
        if (requireSession) {
            var token = SessionAuthFilter.sessionTokenFrom(handshake.header("Cookie")).orElse(null);
            if (!sessionTokens.isValidSession(token)) {
                log.debug("Rejecting websocket connection {}: missing or invalid session cookie", connection.id());
                connection.closeAndAwait();
                return;
            }
        }
        connections.add(connection);
        reportOpen();
        log.debug("WebSocket client connected: {} (total connections: {})", connection.id(), connections.size());
        broadcastQueue.greet(() -> greet(connection));
    }

    private void greet(WebSocketConnection connection) {
        try {
            sendInitialSnapshots(connection);
        } catch (TimeoutException e) {
            log.warn("WS connection {} doesn't take its opening state", connection.id());
        } finally {
            greeted.add(connection);
            if (!connections.contains(connection)) { // closed meanwhile
                greeted.remove(connection);
            }
        }
    }

    /** Tells whether the UI is open; one at a time, so the last one told is how it is. */
    private void reportOpen() {
        synchronized (connections) {
            var open = !connections.isEmpty();
            if (open != reportedOpen) {
                reportedOpen = open;
                uiOpen.fire(new UiOpenEvent(open));
            }
        }
    }

    @OnClose
    public void onClose(WebSocketConnection connection) {
        connections.remove(connection);
        greeted.remove(connection);
        reportOpen();
        log.debug("WebSocket client disconnected: {} (remaining connections: {})", connection.id(), connections.size());
        if (connections.isEmpty()) {
            Thread.ofPlatform().daemon().name("ui-closed-gc").start(EventWebSocket::collectOnceUiStaysClosed);
        }
    }

    /**
     * Serving the UI leaves a few MB of garbage on the heap that the collector has no reason to pick up
     * while the app idles in the tray, so it is collected once the last client has been gone for a while.
     * The wait keeps a page reload, which closes one connection and opens the next, from collecting.
     */
    @SuppressWarnings("CallToSystemGC")
    private static void collectOnceUiStaysClosed() {
        try {
            Thread.sleep(UI_CLOSED_GC_DELAY);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return;
        }
        if (connections.isEmpty() && !AppShutdownState.isShuttingDown()) {
            System.gc();
        }
    }

    /**
     * Sends the opening state to one client, on the thread of {@link WebSocketBroadcastQueue}, so that it precedes anything
     * broadcast to that client. Bounded, and given up at the first frame the client doesn't take, as the others wait meanwhile.
     */
    private void sendInitialSnapshots(WebSocketConnection connection) {
        var save = saveService.get();
        // Before the devices, so the first one the page shows is the first in the user's order.
        send(connection, "the order of the devices", eventBroadcaster::deviceOrder);
        deviceHolder.all().forEach(device -> send(connection, "device " + device.getSerialNumber(), () -> {
            var deviceSave = save.getDeviceSave(device.getSerialNumber());
            return deviceSave == null ? null : new WsDeviceConnectedEvent(eventBroadcaster.snapshot(device, deviceSave));
        }));

        // Saved devices that aren't connected are listed too, drawn from their save.
        eventBroadcaster.offlineSnapshots().forEach(snapshot -> send(connection, "the offline device " + snapshot.serial(), () -> snapshot));

        // Replay any new-version notice detected at startup, since the check may have finished
        // before this client connected and one-shot broadcasts would otherwise be missed.
        send(connection, "the new-version notice", eventBroadcaster::latestNewVersion);

        // The notification lights showing now, also when none are, so a reconnecting client drops what it had.
        send(connection, "the notification lights showing", eventBroadcaster::latestAlertsLit);
        send(connection, "which integrations are connected", eventBroadcaster::latestIntegrationStatus);
        send(connection, "what agents wait for", () -> new WsAgentRequestsEvent(agentRequests.waiting()));
    }

    /** Sends one part of the opening state, if there is any; one that fails leaves the others, except when the client doesn't take it. */
    private void send(WebSocketConnection connection, String what, Supplier<Object> part) {
        try {
            var event = part.get();
            if (event != null) {
                connection.sendText(objectMapper.writeValueAsString(event)).await().atMost(WebSocketBroadcastQueue.SEND_TIMEOUT);
            }
        } catch (TimeoutException e) {
            throw e;
        } catch (Exception e) {
            log.warn("Failed to send {} to new WS connection {}", what, connection.id(), e);
        }
    }

    /**
     * Sends one prepared frame to every connected client, waiting at most {@code timeout} on each.
     *
     * <p>Only {@link WebSocketBroadcastQueue}'s dispatcher thread calls this — never a thread that
     * produced an event, which is the whole point: a client that has stopped reading must not be able
     * to hold the HID input thread, the command thread, or the audio backend's notification threads.
     * The timeout keeps one such client from holding up the others' updates indefinitely too.
     */
    static void sendToAll(String json, Duration timeout) {
        if (AppShutdownState.isShuttingDown()) {
            connections.clear();
            greeted.clear();
            return;
        }
        log.debug("Broadcasting event to {} WebSocket clients: {}", greeted.size(), json);
        greeted.forEach(c -> {
            try {
                c.sendText(json).await().atMost(timeout);
            } catch (Exception e) {
                log.debug("Failed to send event to WS client {}", c.id(), e);
            }
        });
    }
}
