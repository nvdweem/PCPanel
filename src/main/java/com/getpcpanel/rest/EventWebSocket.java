package com.getpcpanel.rest;

import java.time.Duration;
import java.util.concurrent.CopyOnWriteArraySet;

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
import jakarta.enterprise.event.Event;
import jakarta.inject.Inject;
import lombok.extern.log4j.Log4j2;
import tools.jackson.databind.ObjectMapper;

@Log4j2
@WebSocket(path = "/ws/events")
public class EventWebSocket {
    private static final CopyOnWriteArraySet<WebSocketConnection> connections = new CopyOnWriteArraySet<>();
    private static final Duration UI_CLOSED_GC_DELAY = Duration.ofSeconds(5);

    @Inject ObjectMapper objectMapper;
    @Inject DeviceHolder deviceHolder;
    @Inject SaveService saveService;
    @Inject EventBroadcaster eventBroadcaster;
    @Inject LocalHttpGuard localHttpGuard;
    @Inject SessionTokenService sessionTokens;
    @Inject AgentRequests agentRequests;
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
        sendInitialSnapshots(connection);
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
     * Sends the opening state to one client, bounded so a client that never reads cannot hold the
     * connection's open handler for the life of the connection. These go direct rather than through
     * {@link WebSocketBroadcastQueue} because they are addressed to this one client and have to precede
     * anything broadcast to it.
     */
    private void sendInitialSnapshots(WebSocketConnection connection) {
        var save = saveService.get();
        // Before the devices, so the first one the page shows is the first in the user's order.
        try {
            connection.sendText(objectMapper.writeValueAsString(eventBroadcaster.deviceOrder())).await().atMost(WebSocketBroadcastQueue.SEND_TIMEOUT);
        } catch (Exception e) {
            log.warn("Failed to send the order of the devices to new WS connection {}", connection.id(), e);
        }
        deviceHolder.all().forEach(device -> {
            try {
                var deviceSave = save.getDeviceSave(device.getSerialNumber());
                if (deviceSave == null) {
                    log.debug("Skipping initial device_connected for {} because no device save exists", device.getSerialNumber());
                    return;
                }

                var snapshot = eventBroadcaster.snapshot(device, deviceSave);
                var connectedEvent = new WsDeviceConnectedEvent(snapshot);
                var json = objectMapper.writeValueAsString(connectedEvent);
                connection.sendText(json).await().atMost(WebSocketBroadcastQueue.SEND_TIMEOUT);
            } catch (Exception e) {
                log.warn("Failed to send initial device_connected for {} to new WS connection {}", device.getSerialNumber(), connection.id(), e);
            }
        });

        // Saved devices that aren't connected are listed too, drawn from their save.
        eventBroadcaster.offlineSnapshots().forEach(snapshot -> {
            try {
                connection.sendText(objectMapper.writeValueAsString(snapshot)).await().atMost(WebSocketBroadcastQueue.SEND_TIMEOUT);
            } catch (Exception e) {
                log.warn("Failed to send the offline device {} to new WS connection {}", snapshot.serial(), connection.id(), e);
            }
        });

        // Replay any new-version notice detected at startup, since the check may have finished
        // before this client connected and one-shot broadcasts would otherwise be missed.
        var newVersion = eventBroadcaster.latestNewVersion();
        if (newVersion != null) {
            try {
                connection.sendText(objectMapper.writeValueAsString(newVersion)).await().atMost(WebSocketBroadcastQueue.SEND_TIMEOUT);
            } catch (Exception e) {
                log.warn("Failed to send new-version notice to new WS connection {}", connection.id(), e);
            }
        }

        // The notification lights showing now, also when none are, so a reconnecting client drops what it had.
        try {
            connection.sendText(objectMapper.writeValueAsString(eventBroadcaster.latestAlertsLit())).await().atMost(WebSocketBroadcastQueue.SEND_TIMEOUT);
        } catch (Exception e) {
            log.warn("Failed to send the notification lights showing to new WS connection {}", connection.id(), e);
        }

        try {
            connection.sendText(objectMapper.writeValueAsString(eventBroadcaster.latestIntegrationStatus())).await().atMost(WebSocketBroadcastQueue.SEND_TIMEOUT);
        } catch (Exception e) {
            log.warn("Failed to send which integrations are connected to new WS connection {}", connection.id(), e);
        }

        try {
            connection.sendText(objectMapper.writeValueAsString(new WsAgentRequestsEvent(agentRequests.waiting()))).await().atMost(WebSocketBroadcastQueue.SEND_TIMEOUT);
        } catch (Exception e) {
            log.warn("Failed to send what agents wait for to new WS connection {}", connection.id(), e);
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
            return;
        }
        log.debug("Broadcasting event to {} WebSocket clients: {}", connections.size(), json);
        connections.forEach(c -> {
            try {
                c.sendText(json).await().atMost(timeout);
            } catch (Exception e) {
                log.debug("Failed to send event to WS client {}", c.id(), e);
            }
        });
    }
}
