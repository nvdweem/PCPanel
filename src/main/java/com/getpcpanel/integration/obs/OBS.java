package com.getpcpanel.integration.obs;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

import javax.annotation.Nullable;

import com.getpcpanel.commands.IntegrationConnection;
import com.getpcpanel.commands.command.Command;
import com.getpcpanel.integration.IntegrationStateChanged.Source;
import com.getpcpanel.integration.StateChangedEvent;
import com.getpcpanel.integration.obs.command.CommandObs;
import com.getpcpanel.profile.SaveService;
import com.getpcpanel.profile.SaveService.SaveEvent;
import com.getpcpanel.util.concurrent.ReconnectBackoff;
import com.getpcpanel.util.concurrent.ReconnectOnUse;

import io.quarkus.scheduler.Scheduled;
import jakarta.annotation.PreDestroy;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Event;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Inject;
import lombok.extern.log4j.Log4j2;
import tools.jackson.databind.ObjectMapper;

/**
 * OBS integration via a custom OBS WebSocket 5 client.
 *
 * <p>Connects automatically when {@code obsEnabled=true} in the user's settings.
 * Reconnects within 30 s if the connection is lost, and at once when OBS comes to the front or a control uses it.
 * Fires {@link OBSConnectEvent} and {@link OBSMuteEvent} CDI events, and {@link StateChangedEvent} for its outputs, scenes and volumes.
 */
@Log4j2
@ApplicationScoped
public final class OBS implements IntegrationConnection {
    private static final long CONNECT_TIMEOUT_MS = 5_000;
    /**
     * Spaces out reconnect attempts when OBS is down (base = the scheduled interval). An attempt is one refused
     * connection, mostly on this PC, so the cap stays low enough to notice an OBS that started in the background.
     */
    private final ReconnectBackoff backoff = new ReconnectBackoff(10_000, 30_000);
    private final ReconnectOnUse reconnectOnUse = new ReconnectOnUse("obs", ReconnectOnUse.DEFAULT_COOLDOWN_MS,
            this::isUnavailable, this::reconnectNow);

    @Inject SaveService save;
    @Inject Event<OBSConnectEvent> connectEvent;
    @Inject Event<OBSMuteEvent> muteEvent;
    @Inject Event<StateChangedEvent> stateEvent;
    @Inject ObjectMapper objectMapper;

    private ObsWebSocketClient client;
    /** Last-applied OBS config (enabled + address/port/password), so an unrelated save never drops a healthy connection. */
    private String appliedConfig;
    /** Dev/test override: when non-null, the source mute state reported to the mute-color layer (see {@link #simulateSourceMute}). */
    private volatile Map<String, Boolean> simulatedMuteState;
    /** Cached source-&gt;muted state, fed by the on-connect snapshot + every InputMuteStateChanged push, so
     *  the mute-color layer reads it without a blocking OBS round-trip (see {@link #getSourcesWithMuteState}). */
    private final Map<String, Boolean> muteStateCache = new java.util.concurrent.ConcurrentHashMap<>();
    /** Whether OBS records, streams, and so on: the on-connect snapshot, then every state change OBS pushes. */
    private final Map<ObsOutput, ObsOutput.State> outputs = new java.util.concurrent.ConcurrentHashMap<>();

    /** How long the recording and the stream have run, asked at each start, stop and pause. */
    private final Map<ObsOutput, ObsRunTime> runTimes = new java.util.concurrent.ConcurrentHashMap<>();
    /** Source to volume (0–100): the on-connect snapshot, then every change OBS pushes. */
    private final Map<String, Integer> volumes = new java.util.concurrent.ConcurrentHashMap<>();
    @Nullable private volatile String scene;
    private volatile List<String> scenes = List.of();

    /**
     * Apply OBS connection changes the moment settings are saved — including the initial SaveEvent
     * fired at startup, which is what makes OBS connect on launch. Without observing SaveEvent the
     * bean is only created lazily on the first scheduled tick, so the initial connection (and any
     * enable/host/port/password change) would be delayed by up to one interval. The scheduler
     * still owns periodic reconnect when OBS drops.
     */
    // synchronized: the SaveEvent observer (REST/Debouncer thread) and the @Scheduled tick (scheduler
    // thread) both mutate `client`/`appliedConfig` via connect(). Without serialization the two connect()
    // calls interleave and one freshly-created, open websocket client is overwritten and leaked.
    public synchronized void settingsChanged(@Observes SaveEvent event) {
        var settings = event.save();
        var config = settings.isObsEnabled() + "|" + settings.getObsAddress() + "|" + settings.getObsPort() + "|" + settings.getObsPassword();
        if (config.equals(appliedConfig)) {
            return;
        }
        appliedConfig = config;
        if (client != null) {
            var wasConnected = client.isConnected();
            client.disconnect();
            client = null;
            if (wasConnected) { // closed from here, OBS' client reports no lost connection
                fireChanged();
            }
        }
        backoff.onSuccess(); // clear the gate so the new settings connect immediately
        reconnectIfNeeded();
    }

    @PreDestroy
    public synchronized void destroy() {
        if (client != null) {
            client.disconnect();
        }
    }

    @Scheduled(every = "10s")
    public synchronized void reconnectIfNeeded() {
        var settings = save.get();
        if (!settings.isObsEnabled()) {
            backoff.onSuccess(); // nothing to connect → keep the gate clear so enabling reconnects at once
            return;
        }
        if (client != null && client.isConnected()) {
            backoff.onSuccess();
            return;
        }
        if (!backoff.ready(System.currentTimeMillis())) {
            return;
        }
        connect(settings.getObsAddress(), parsePort(settings.getObsPort()), settings.getObsPassword());
        // OBS authentication completes asynchronously, so we can't tell success here; record an attempt
        // and let the next tick's isConnected() check clear the backoff once the handshake completes.
        backoff.onFailure(System.currentTimeMillis());
    }

    @Override
    public boolean owns(Command command) {
        return command instanceof CommandObs;
    }

    @Override
    public Set<String> appNames() {
        return Set.of("obs64", "obs32", "obs");
    }

    @Override
    public void onUsed() {
        reconnectOnUse.request();
    }

    private boolean isUnavailable() {
        return save.get().isObsEnabled() && !isConnected();
    }

    private synchronized void reconnectNow() {
        backoff.reset();
        reconnectIfNeeded();
    }

    private synchronized void connect(String host, int port, String password) {
        try {
            if (client != null) {
                client.disconnect();
            }
            client = new ObsWebSocketClient(objectMapper, password,
                    this::onConnectionChanged,
                    event -> {
                        muteStateCache.put(event.input(), event.muted());
                        muteEvent.fire(event);
                    });
            var c = client;
            c.onOutputChange((output, state) -> {
                outputsTold(Map.of(output, state));
                CompletableFuture.runAsync(() -> readRunTime(c, output));
            });
            c.onSceneChange(this::sceneTold, () -> CompletableFuture.runAsync(() -> readScenes(c)));
            c.onVolumeChange(this::volumeTold);
            client.connect(host, port, CONNECT_TIMEOUT_MS);
            log.debug("OBS: connecting to {}:{}", host, port);
        } catch (Exception e) {
            log.debug("OBS: connection attempt failed: {}", e.getMessage());
        }
    }

    /** Connection-state callback from the websocket client (its own thread). */
    private void onConnectionChanged(boolean connected) {
        connectEvent.fire(new OBSConnectEvent(connected));
        if (connected) {
            var c = client;
            if (c != null) {
                // Snapshot the initial mute state OFF the websocket thread: getSourcesWithMuteState() is a
                // blocking request-response, which would deadlock if run on the ws read thread and froze the
                // audio-event thread when it used to run there (the bug this whole cache fixes).
                java.util.concurrent.CompletableFuture.runAsync(() -> primeMuteCache(c));
                java.util.concurrent.CompletableFuture.runAsync(() -> {
                    outputsTold(c.getOutputStates());
                    readRunTime(c, ObsOutput.record);
                    readRunTime(c, ObsOutput.stream);
                });
                CompletableFuture.runAsync(() -> readScenes(c));
                CompletableFuture.runAsync(() -> {
                    c.getSourceVolumes().forEach(volumes::putIfAbsent); // a change pushed meanwhile is newer
                    fireChanged();
                });
            }
        } else {
            muteStateCache.clear();
            outputs.clear();
            runTimes.clear();
            volumes.clear();
            scene = null;
            scenes = List.of();
        }
    }

    private void readScenes(ObsWebSocketClient c) {
        var state = c.getSceneState();
        if (state != null) {
            scene = state.current();
            scenes = state.all();
            fireChanged();
        }
    }

    private void readRunTime(ObsWebSocketClient c, ObsOutput output) {
        if (output != ObsOutput.record && output != ObsOutput.stream) {
            return;
        }
        var millis = output(output).active() ? c.getDuration(output) : -1;
        if (millis < 0) {
            runTimes.remove(output);
        } else {
            runTimes.put(output, new ObsRunTime(millis, System.currentTimeMillis(), !output(output).paused()));
        }
        fireChanged();
    }

    /** Takes in what OBS told of its outputs. */
    void outputsTold(Map<ObsOutput, ObsOutput.State> told) {
        var changed = false;
        for (var entry : told.entrySet()) {
            var before = outputs.put(entry.getKey(), entry.getValue());
            changed |= !entry.getValue().equals(before == null ? ObsOutput.State.OFF : before);
        }
        if (changed) {
            fireChanged();
        }
    }

    void sceneTold(String name) {
        var before = scene;
        scene = name;
        if (!name.equals(before)) {
            fireChanged();
        }
    }

    void volumeTold(String source, int volume) {
        var before = volumes.put(source, volume);
        if (before == null || before != volume) {
            fireChanged();
        }
    }

    private void fireChanged() {
        stateEvent.fire(new StateChangedEvent(Source.obs));
    }

    /** One-time initial mute-state snapshot after connect; then InputMuteStateChanged keeps the cache fresh. */
    private void primeMuteCache(ObsWebSocketClient c) {
        try {
            var snapshot = c.getSourcesWithMuteState();
            muteStateCache.keySet().retainAll(snapshot.keySet());
            snapshot.forEach((source, muted) -> {
                muteStateCache.put(source, muted);
                // Now the state is known, drive a mute-color recompute (the connect-time recompute likely
                // ran before this async snapshot landed).
                muteEvent.fire(new OBSMuteEvent(source, muted));
            });
        } catch (RuntimeException e) {
            log.debug("OBS: initial mute-state snapshot failed: {}", e.getMessage());
        }
    }

    private static int parsePort(String port) {
        try {
            return Integer.parseInt(port);
        } catch (NumberFormatException e) {
            return 4455;
        }
    }

    // --- Public API used by command classes ---

    public boolean isConnected() {
        return client != null && client.isConnected();
    }

    /** Whether an output of OBS runs now (and a recording is paused), as OBS last told; off when not connected. */
    public ObsOutput.State output(ObsOutput output) {
        return isConnected() ? outputs.getOrDefault(output, ObsOutput.State.OFF) : ObsOutput.State.OFF;
    }

    /** How long the recording or stream has run, such as {@code 1:02:03}; null when it doesn't. */
    @Nullable
    public String runTime(ObsOutput output) {
        var time = output(output).active() ? runTimes.get(output) : null;
        return time == null ? null : time.text(System.currentTimeMillis());
    }

    /** The scene OBS shows, as it last told; null when not connected. */
    @Nullable
    public String scene() {
        return isConnected() ? scene : null;
    }

    /** The scenes, as OBS last told. */
    public List<String> scenes() {
        return isConnected() ? scenes : List.of();
    }

    /** A source's volume, 0–100, as OBS last told; null when it isn't known. */
    @Nullable
    public Integer sourceVolume(String source) {
        return isConnected() ? volumes.get(source) : null;
    }

    public List<String> getSourcesWithAudio() {
        return isConnected() ? client.getSourcesWithAudio() : List.of();
    }

    public Map<String, Boolean> getSourcesWithMuteState() {
        var simulated = simulatedMuteState;
        if (simulated != null) {
            return simulated;
        }
        // Read the cache, never a live OBS round-trip: this is called from the mute-color recompute that
        // runs on native-audio / Wave Link / VoiceMeeter event threads, which must never block on OBS.
        return isConnected() ? Map.copyOf(muteStateCache) : Map.of();
    }

    /**
     * Dev/test hook: report {@code source} as muted/unmuted and fire {@link OBSMuteEvent} through the
     * normal path, exactly as an OBS {@code InputMuteStateChanged} event would — so the mute-override
     * color can be exercised without a real OBS connection. Mirrors Wave Link's channel-state sim.
     */
    public void simulateSourceMute(String source, boolean muted) {
        var state = simulatedMuteState;
        if (state == null) {
            state = new java.util.concurrent.ConcurrentHashMap<>();
            simulatedMuteState = state;
        }
        state.put(source, muted);
        muteEvent.fire(new OBSMuteEvent(source, muted));
    }

    public List<String> getScenes() {
        return isConnected() ? client.getScenes() : List.of();
    }

    public void setSourceVolume(String sourceName, int vol) {
        if (isConnected()) {
            client.setSourceVolume(sourceName, vol);
        }
    }

    public void toggleSourceMute(String sourceName) {
        if (isConnected()) {
            client.toggleSourceMute(sourceName);
        }
    }

    public void setSourceMute(String sourceName, boolean mute) {
        if (isConnected()) {
            client.setSourceMute(sourceName, mute);
        }
    }

    /**
     * Mutes or unmutes a source unless it already is, for a dial that says so on every reading. The known state changes
     * at once, so a quick move back is not compared with a mute OBS has yet to report.
     */
    public void ensureSourceMute(String sourceName, boolean mute) {
        if (!isConnected()) {
            return;
        }
        var before = muteStateCache.replace(sourceName, mute);
        if (before == null || before != mute) {
            client.setSourceMute(sourceName, mute);
        }
    }

    public void setCurrentScene(String sceneName) {
        if (isConnected()) {
            client.setCurrentScene(sceneName);
        }
    }

    /** Performs a no-payload OBS request (e.g. {@code StartStream}, {@code ToggleRecord}, {@code StartVirtualCam}). */
    public void performAction(String requestType) {
        if (isConnected()) {
            client.performAction(requestType);
        }
    }

    /** Returns null on success, or an error message on failure. */
    public String test(String address, int port, String password, long timeout) {
        var tester = new ObsWebSocketClient(objectMapper, password, c -> {}, e -> {});
        try {
            tester.connect(address, port, timeout);
            Thread.sleep(500); // allow hello/identify exchange
            return tester.isConnected() ? null : "Connected but not authenticated";
        } catch (Exception e) {
            return e.getMessage();
        } finally {
            tester.disconnect();
        }
    }
}

