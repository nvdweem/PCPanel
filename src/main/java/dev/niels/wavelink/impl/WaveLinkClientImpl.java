package dev.niels.wavelink.impl;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiConsumer;
import java.util.function.BinaryOperator;
import java.util.function.Consumer;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

import org.apache.commons.lang3.StringUtils;
import org.apache.commons.lang3.SystemUtils;
import org.apache.commons.lang3.math.NumberUtils;

import dev.niels.wavelink.IWaveLinkClient;
import dev.niels.wavelink.IWaveLinkClientEventListener;
import dev.niels.wavelink.impl.model.WaveLinkApp;
import dev.niels.wavelink.impl.model.WaveLinkChannel;
import dev.niels.wavelink.impl.model.WaveLinkEffect;
import dev.niels.wavelink.impl.model.WaveLinkGain;
import dev.niels.wavelink.impl.model.WaveLinkInput;
import dev.niels.wavelink.impl.model.WaveLinkInputDevice;
import dev.niels.wavelink.impl.model.WaveLinkMainOutput;
import dev.niels.wavelink.impl.model.WaveLinkMix;
import dev.niels.wavelink.impl.model.WaveLinkOutput;
import dev.niels.wavelink.impl.model.WaveLinkOutputDevice;
import dev.niels.wavelink.impl.model.WithId;
import dev.niels.wavelink.impl.rpc.WaveLinkAddToChannelCommand;
import dev.niels.wavelink.impl.rpc.WaveLinkAddToChannelCommand.WaveLinkAddToChannelParams;
import dev.niels.wavelink.impl.rpc.WaveLinkChannelChangedCommand;
import dev.niels.wavelink.impl.rpc.WaveLinkChannelsChangedCommand;
import dev.niels.wavelink.impl.rpc.WaveLinkFocusedAppChangedCommand;
import dev.niels.wavelink.impl.rpc.WaveLinkInputDeviceChangedCommand;
import dev.niels.wavelink.impl.rpc.WaveLinkJsonRpcCommand;
import dev.niels.wavelink.impl.rpc.WaveLinkMixChangedCommand;
import dev.niels.wavelink.impl.rpc.WaveLinkOutputDeviceChangedCommand;
import dev.niels.wavelink.impl.rpc.WaveLinkSetChannelCommand;
import dev.niels.wavelink.impl.rpc.WaveLinkSetInputDeviceCommand;
import dev.niels.wavelink.impl.rpc.WaveLinkSetMixCommand;
import dev.niels.wavelink.impl.rpc.WaveLinkSetOutputDeviceCommand;
import dev.niels.wavelink.impl.rpc.WaveLinkSetOutputDeviceCommand.WaveLinkSetOutputDeviceParams;
import lombok.Getter;
import lombok.extern.log4j.Log4j2;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

@Log4j2
public abstract class WaveLinkClientImpl implements IWaveLinkClient, AutoCloseable {
    private static final int DEFAULT_WAVELINK_PORT = 1884;
    /**
     * How long an open connection may go without any inbound frame (a Wave Link message or a pong reply
     * to our ping) before it is treated as dead. A half-open socket — one the OS never delivered a close
     * for, so {@link #isConnected()} still reports it open — stops producing inbound frames, and this
     * window is what turns that silent death into a reconnect. Sized at ~3 missed 10s pings.
     */
    private static final long INBOUND_INACTIVITY_TIMEOUT_MS = 35_000;
    /**
     * Grace period after the socket opens for the post-connect handshake ({@code getInfo}) to complete.
     * If it has not — e.g. Wave Link is still starting up right after a reboot and never answers — the
     * open-but-uninitialised connection is reconnected rather than left holding no channel data.
     */
    private static final long HANDSHAKE_GRACE_MS = 20_000;
    /**
     * How many requests in a row may go unanswered before the connection is treated as dead. The write
     * side dies on its own: a socket keeps delivering pongs and pushes while nothing we send reaches
     * Wave Link, which inbound liveness reads as perfectly healthy. Two is the smallest run that is not
     * a single hiccup, and each costs a request timeout, so a genuinely broken write side is caught
     * within a couple of commands rather than never.
     */
    private static final int UNANSWERED_REQUEST_LIMIT = 2;
    private CompletableFuture<WebSocket> websocket = CompletableFuture.completedFuture(null);
    private WaveLinkListener waveLinkListener;
    private final HttpClient client;
    private final List<IWaveLinkClientEventListener> listeners = new CopyOnWriteArrayList<>();
    @Getter private final Map<String, WaveLinkInputDevice> inputDevices = new ConcurrentHashMap<>();
    @Getter private final Map<String, WaveLinkOutputDevice> outputDevices = new ConcurrentHashMap<>();
    @Getter private final Map<String, WaveLinkChannel> channels = new ConcurrentHashMap<>();
    @Getter private final Map<String, WaveLinkMix> mixes = new ConcurrentHashMap<>();
    private final LevelQueue channelLevels = new LevelQueue();
    private final LevelQueue mixLevels = new LevelQueue();
    @Getter private volatile boolean initialized;
    /** Wall-clock ms of the last inbound frame (Wave Link message or pong); 0 when not connected. */
    private volatile long lastInboundActivityMs;
    /** Wall-clock ms the current socket opened; 0 when not connected. Bounds the handshake grace. */
    private volatile long connectedAtMs;
    /** Requests sent since the last one Wave Link answered; the write side's liveness signal. */
    private final AtomicInteger unansweredRequests = new AtomicInteger();
    @Getter private String mainOutputDeviceId;
    @Getter private WaveLinkApp lastFocusApp = WaveLinkApp.EMPTY;

    protected WaveLinkClientImpl(boolean autoConnect) {
        this(HttpClient.newHttpClient(), autoConnect);
    }

    /** @param client opens the websocket; pass an application-wide one to share its threads. */
    protected WaveLinkClientImpl(HttpClient client, boolean autoConnect) {
        this.client = client;
        if (autoConnect) {
            connect();
        }
    }

    @Override
    public boolean isConnected() {
        var ws = websocket.getNow(null);
        if (ws == null) {
            return false;
        }
        return !ws.isInputClosed() && !ws.isOutputClosed();
    }

    @Override
    public void ping() {
        Optional.ofNullable(websocket.getNow(null))
                .ifPresent(ws ->
                        ws.sendPing(ByteBuffer.wrap("ping".getBytes())).exceptionally(ex -> {
                            if (ex instanceof IOException) {
                                ensureDisconnect();
                            }
                            return null;
                        })
                );
    }

    private void ensureDisconnect() {
        var currentWs = websocket.getNow(null);
        if (currentWs != null) {
            currentWs.abort();
        }
        websocket = CompletableFuture.completedFuture(null);
        resetConnectionState();
    }

    /**
     * Whether the connection is not just open but actually alive and usable: the socket is open, the
     * post-connect handshake has completed (or is still within its grace window), and Wave Link has sent
     * a frame recently. This is the reconnect decision's health signal, so a half-open socket or a
     * stalled handshake — both of which leave {@link #isConnected()} reporting open — is detected and
     * reconnected instead of silently swallowing every command until the app is restarted.
     */
    public boolean isConnectionHealthy(long nowMs) {
        if (!isConnected()) {
            return false;
        }
        if (!initialized && nowMs - connectedAtMs > HANDSHAKE_GRACE_MS) {
            return false;
        }
        if (unansweredRequests.get() >= UNANSWERED_REQUEST_LIMIT) {
            return false;
        }
        return nowMs - lastInboundActivityMs < INBOUND_INACTIVITY_TIMEOUT_MS;
    }

    /** Records that Wave Link answered a request — proof the link still carries what we send. */
    public void recordRequestAnswered() {
        unansweredRequests.set(0);
    }

    /** Records a request Wave Link never answered, or that never made it onto the wire. */
    public void recordRequestUnanswered() {
        unansweredRequests.incrementAndGet();
    }

    /** Records the socket opening: starts the handshake-grace clock and counts as fresh activity. */
    public void markConnected(long nowMs) {
        connectedAtMs = nowMs;
        lastInboundActivityMs = nowMs;
    }

    /** Records an inbound frame (Wave Link message or pong) — proof the peer is still alive. */
    public void recordInboundActivity(long nowMs) {
        lastInboundActivityMs = nowMs;
    }

    /** Clears the liveness bookkeeping so a closed connection can never still look healthy. */
    public void markDisconnected() {
        resetConnectionState();
    }

    private void resetConnectionState() {
        initialized = false;
        connectedAtMs = 0;
        lastInboundActivityMs = 0;
        // A fresh socket must not inherit the dead one's tally, or it is condemned before it is used.
        unansweredRequests.set(0);
        channelLevels.clear();
        mixLevels.clear();
    }

    private CompletableFuture<WebSocket> connect() {
        ensureDisconnect();

        log.debug("Connecting");
        waveLinkListener = new WaveLinkListener(this);
        websocket = client.newWebSocketBuilder()
                          .header("Origin", "streamdeck://")
                          .buildAsync(URI.create("ws://127.0.0.1:" + getWaveLinkPort()), waveLinkListener)
                          .exceptionally(ex -> {
                              trigger(l -> l.onError(ex));
                              return null;
                          });
        return websocket;
    }

    @Override
    public CompletableFuture<Void> reconnect() {
        return disconnect()
                .thenAccept(x -> connect())
                .exceptionallyCompose(ex -> connect().thenAccept(x -> log.error("Connect after error", ex)));
    }

    @Override
    public CompletableFuture<Void> disconnect() {
        if (isConnected()) {
            var wsa = new WebSocket[1];
            return websocket
                    .thenCompose(
                            ws -> {
                                wsa[0] = ws;
                                return ws == null
                                        ? CompletableFuture.completedFuture(null)
                                        : ws.sendClose(WebSocket.NORMAL_CLOSURE, "Reconnecting").thenAccept(x -> {
                                });
                            }
                    )
                    .exceptionally(ex -> {
                        log.warn("Error disconnecting websocket", ex);
                        if (wsa[0] != null) {
                            wsa[0].abort();
                        }
                        return null;
                    });
        }
        return CompletableFuture.completedFuture(null);
    }

    @Override
    public void addListener(IWaveLinkClientEventListener listener) {
        listeners.add(listener);
    }

    @Override
    public void removeListener(IWaveLinkClientEventListener listener) {
        listeners.remove(listener);
    }

    @Override
    public void setInput(WaveLinkInputDevice device, @Nullable Double value, @Nullable Boolean mute) {
        if (device.inputs() == null) {
            return;
        }
        // Apply to every input of the device (a typical mic has one whose id equals the device id). A null
        // value/mute is omitted from the payload (NON_NULL), so a level-only or mute-only set never touches
        // the other — matching how Wave Link itself pushes partial input changes.
        send(new WaveLinkSetInputDeviceCommand().setParams(
                device.blankWithInputs()
                      .withInputs(input -> input.blank()
                                                .withGain(value == null ? null : WaveLinkGain.of(value))
                                                .withIsMuted(mute))
        ));
    }

    @Override
    public void setChannel(WaveLinkChannel channel, @Nullable WaveLinkMix mix, @Nullable Double value, @Nullable Boolean mute) {
        var newChannel = channel.blank();
        if (mix == null) {
            channelLevels.set(channel.id(), channel.level(), value, mute, (l, m) -> send(new WaveLinkSetChannelCommand().setParams(newChannel.withLevel(l).withIsMuted(m))));
        } else {
            setChannel(newChannel.withMixes(List.of(mix.withLevel(value).withIsMuted(mute))));
        }
    }

    @Override
    public void setChannel(WaveLinkChannel channel) {
        send(new WaveLinkSetChannelCommand().setParams(channel));
    }

    @Override
    public void addCurrentToChannel(WaveLinkChannel channel) {
        if (lastFocusApp.isEmpty()) {
            log.info("WaveLink does not have focus app set, cannot add current to channel");
            return;
        }
        send(new WaveLinkAddToChannelCommand().setParams(
                new WaveLinkAddToChannelParams(lastFocusApp.id(), channel.id())
        ));
    }

    @Override
    public void setChannelAudioEffect(WaveLinkChannel channel, WaveLinkEffect effect) {
        send(new WaveLinkSetChannelCommand().setParams(
                channel.blank()
                       .withEffects(List.of(effect.blank().withIsEnabled(effect.isEnabled())))
        ));
    }

    @Override
    public void setMix(WaveLinkMix mix, @Nullable Double value, @Nullable Boolean mute) {
        mixLevels.set(mix.id(), mix.level(), value, mute, (l, m) -> send(new WaveLinkSetMixCommand().setParams(mix.blank().withLevel(l).withIsMuted(m))));
    }

    @Override
    public void setMixOutput(WaveLinkOutputDevice outputDevice, WaveLinkOutput output) {
        send(new WaveLinkSetOutputDeviceCommand().setParams(new WaveLinkSetOutputDeviceParams(
                outputDevice.blank().withOutputs(List.of(output)),
                null
        )));
    }

    @Override
    public void setOutput(WaveLinkOutputDevice outputDevice, @Nullable Double value, @Nullable Boolean mute) {
        if (outputDevice.outputs() == null)
            return;

        send(new WaveLinkSetOutputDeviceCommand().setParams(new WaveLinkSetOutputDeviceParams(
                outputDevice.blankWithOutputs()
                            .withOutputs(o -> o.blank().withLevel(value).withIsMuted(mute)),
                null
        )));
    }

    @Override
    public void setMainOutput(WaveLinkOutputDevice outputDevice) {
        send(new WaveLinkSetOutputDeviceCommand().setParams(new WaveLinkSetOutputDeviceParams(
                null,
                new WaveLinkMainOutput(outputDevice.id())
        )));
    }

    @Nonnull
    public WaveLinkInputDevice getInputDeviceFromId(String id) {
        return inputDevices.getOrDefault(id, new WaveLinkInputDevice(id, null, null, null));
    }

    @Nonnull
    public WaveLinkOutputDevice getOutputDeviceFromId(String id) {
        return outputDevices.getOrDefault(id, new WaveLinkOutputDevice(id, null, null, null));
    }

    @Override
    @Nonnull
    public WaveLinkChannel getChannelFromId(String id) {
        return channels.getOrDefault(id, new WaveLinkChannel(id, null, null, null, null, null, null, null, null));
    }

    @Override
    @Nonnull
    public WaveLinkMix getMixFromId(String id) {
        return mixes.getOrDefault(id, new WaveLinkMix(id, null, null, null, null));
    }

    @Override
    public void close() {
        try {
            var socket = websocket.join();
            if (socket != null && (!socket.isInputClosed() || !socket.isOutputClosed())) {
                socket.sendClose(WebSocket.NORMAL_CLOSURE, "Done");
            }
        } catch (Exception e) {
            log.error("Error closing websocket", e);
        }
    }

    protected <R> CompletableFuture<R> send(WaveLinkJsonRpcCommand<?, R> message) {
        return waveLinkListener.sendExpectingResult(message);
    }

    void onCommand(WaveLinkJsonRpcCommand<?, ?> message) {
        if (message instanceof WaveLinkChannelChangedCommand channelChanged) {
            updateEntry(IWaveLinkClientEventListener::channelChanged, channels, mergeWithCached(withReachedLevel(channelChanged.getParams())));
        } else if (message instanceof WaveLinkChannelsChangedCommand channelsChanged) {
            updateEntries(IWaveLinkClientEventListener::channelsChanged, channels, channelsChanged.getParams().channels());
        } else if (message instanceof WaveLinkOutputDeviceChangedCommand deviceChanged) {
            updateEntry(IWaveLinkClientEventListener::outputDeviceChanged, outputDevices, mergeOutputWithCached(deviceChanged.getParams()));
        } else if (message instanceof WaveLinkInputDeviceChangedCommand inputChanged) {
            updateEntry(IWaveLinkClientEventListener::inputDeviceChanged, inputDevices, mergeInputWithCached(inputChanged.getParams()));
        } else if (message instanceof WaveLinkMixChangedCommand mixChanged) {
            updateEntry(IWaveLinkClientEventListener::mixChanged, mixes, mergeMix(mixes.get(mixChanged.getParams().id()), withReachedLevel(mixChanged.getParams())));
        } else if (message instanceof WaveLinkFocusedAppChangedCommand appChanged) {
            setLastFocusApp(appChanged.getParams());
        } else {
            log.info("Received unhandled message: {}", message);
        }
    }

    private WaveLinkChannel withReachedLevel(WaveLinkChannel push) {
        return push.withLevel(channelLevels.reported(push.id(), push.level()));
    }

    private WaveLinkMix withReachedLevel(WaveLinkMix push) {
        return push.withLevel(mixLevels.reported(push.id(), push.level()));
    }

    private void setLastFocusApp(WaveLinkApp app) {
        lastFocusApp = app;
        trigger(l -> l.focusedAppChanged(app));
    }

    private <T extends WithId> void updateEntries(Consumer<IWaveLinkClientEventListener> event, Map<String, T> entries, List<T> newEntries) {
        synchronized (entries) {
            entries.clear();
            newEntries.forEach(entry -> entries.put(entry.id(), entry));
        }
        trigger(event);
    }

    private <T extends WithId> void updateEntry(BiConsumer<IWaveLinkClientEventListener, T> event, Map<String, T> entries, T entry) {
        entries.put(entry.id(), entry);
        trigger(e -> event.accept(e, entry));
    }

    /**
     * Dev/test hook: inject a channel state into the model and fire {@code channelChanged} through the
     * normal listener path, exactly as an incoming Wave Link update would. Lets the MCP test harness
     * simulate a channel mute without the real Wave Link app running.
     */
    public void simulateChannelState(WaveLinkChannel channel) {
        updateEntry(IWaveLinkClientEventListener::channelChanged, channels, channel);
    }

    void updateInputDevices(List<WaveLinkInputDevice> waveLinkInputDevices) {
        updateEntries(IWaveLinkClientEventListener::inputDevicesChanged, inputDevices, waveLinkInputDevices);
    }

    void updateOutputDevices(List<WaveLinkOutputDevice> waveLinkOutputDevices, WaveLinkMainOutput waveLinkMainOutput) {
        mainOutputDeviceId = waveLinkMainOutput.outputDeviceId();
        updateEntries(IWaveLinkClientEventListener::outputDevicesChanged, outputDevices, waveLinkOutputDevices);
    }

    void updateChannels(List<WaveLinkChannel> channels) {
        updateEntries(IWaveLinkClientEventListener::channelsChanged, this.channels, channels);
    }

    void updateMixes(List<WaveLinkMix> mixes) {
        updateEntries(IWaveLinkClientEventListener::mixesChanged, this.mixes, mixes);
    }

    void trigger(Consumer<IWaveLinkClientEventListener> event) {
        listeners.forEach(event);
    }

    public void setInitialized() {
        log.info("Connected to Wave Link and initialized");
        initialized = true;
        trigger(IWaveLinkClientEventListener::initialized);
    }

    /**
     * Merges a {@code channelChanged} push with the cached channel. A push names only what changed: Wave Link reports a level
     * and a mute in messages of their own, even when one command set both, and leaves out the image. Whatever it leaves out
     * keeps its cached value. The apps are in the push when an app is added or removed, and then replace the cached ones.
     */
    private WaveLinkChannel mergeWithCached(WaveLinkChannel params) {
        var existing = channels.get(params.id());
        if (existing == null) {
            return params;
        }
        return new WaveLinkChannel(
                params.id(),
                orCached(params.name(), existing.name()),
                orCached(params.type(), existing.type()),
                mergeById(existing.mixes(), params.mixes(), WaveLinkClientImpl::mergeMix),
                orCached(params.level(), existing.level()),
                orCached(params.isMuted(), existing.isMuted()),
                params.apps().isEmpty() ? existing.apps() : params.apps(),
                params.effects().isEmpty() ? existing.effects() : params.effects(),
                orCached(params.image(), existing.image()));
    }

    /** Merges a mix, or a channel's place in one, with the cached one; as partial as {@link #mergeWithCached} describes. */
    private static WaveLinkMix mergeMix(@Nullable WaveLinkMix cached, WaveLinkMix push) {
        if (cached == null) {
            return push;
        }
        return new WaveLinkMix(
                push.id(),
                orCached(push.name(), cached.name()),
                orCached(push.level(), cached.level()),
                orCached(push.isMuted(), cached.isMuted()),
                orCached(push.image(), cached.image()));
    }

    /** Merges an {@code outputDeviceChanged} push with the cached device; as partial as {@link #mergeWithCached} describes. */
    private WaveLinkOutputDevice mergeOutputWithCached(WaveLinkOutputDevice params) {
        var existing = outputDevices.get(params.id());
        if (existing == null) {
            return params;
        }
        return new WaveLinkOutputDevice(
                params.id(),
                orCached(params.name(), existing.name()),
                orCached(params.isWaveDevice(), existing.isWaveDevice()),
                mergeById(existing.outputs(), params.outputs(), WaveLinkClientImpl::mergeOutput));
    }

    private static WaveLinkOutput mergeOutput(@Nullable WaveLinkOutput cached, WaveLinkOutput push) {
        if (cached == null) {
            return push;
        }
        return new WaveLinkOutput(
                push.id(),
                orCached(push.name(), cached.name()),
                orCached(push.isMuted(), cached.isMuted()),
                orCached(push.level(), cached.level()),
                orCached(push.mixId(), cached.mixId()));
    }

    /** The cached entries in their order, each merged with its push, then the entries that are new. */
    @Nullable
    private static <T extends WithId> List<T> mergeById(@Nullable List<T> cached, @Nullable List<T> pushed, BinaryOperator<T> merge) {
        if (cached == null || pushed == null) {
            return pushed == null ? cached : pushed;
        }
        var merged = new LinkedHashMap<String, T>();
        cached.forEach(entry -> merged.put(entry.id(), entry));
        pushed.forEach(entry -> merged.merge(entry.id(), entry, merge));
        return List.copyOf(merged.values());
    }

    @Nullable
    private static <T> T orCached(@Nullable T pushed, @Nullable T cached) {
        return pushed == null ? cached : pushed;
    }

    /**
     * Merges an {@code inputDeviceChanged} push with the cached input device. The push is partial: a gain
     * change carries the input's gain but not its mute, and a mute change carries the mute but not the gain
     * — so each input is merged with its cached counterpart, keeping the unchanged sub-field (and the
     * name/deviceType the push may omit). Otherwise toggling mute would wipe the cached gain, and vice versa.
     */
    private WaveLinkInputDevice mergeInputWithCached(WaveLinkInputDevice params) {
        var existing = inputDevices.get(params.id());
        if (existing == null || existing.inputs() == null || params.inputs() == null) {
            return params;
        }
        var cachedById = new HashMap<String, WaveLinkInput>();
        existing.inputs().forEach(input -> cachedById.put(input.id(), input));
        var mergedInputs = params.inputs().stream().map(input -> {
            var cached = cachedById.get(input.id());
            if (cached == null) {
                return input;
            }
            return new WaveLinkInput(
                    input.id(),
                    input.name() != null ? input.name() : cached.name(),
                    input.gain() != null ? input.gain() : cached.gain(),
                    input.isMuted() != null ? input.isMuted() : cached.isMuted());
        }).toList();
        var name = params.name() != null ? params.name() : existing.name();
        var deviceType = params.deviceType() != null ? params.deviceType() : existing.deviceType();
        return new WaveLinkInputDevice(params.id(), name, deviceType, mergedInputs);
    }

    /**
     * The websocket endpoint Wave Link advertises on disk: the port it listens on, and when it wrote
     * that. Wave Link picks a fresh port and rewrites the descriptor every time it starts, so a stamp
     * that differs from the last one seen is proof a new Wave Link is now up — the signal the reconnect
     * loop needs to tell "still not running" apart from "running, and we simply haven't retried yet".
     */
    public record WaveLinkEndpoint(int port, long publishedAtMs) {
    }

    /** The currently advertised {@link WaveLinkEndpoint}, or null when no descriptor can be read. */
    @Nullable
    public WaveLinkEndpoint readEndpoint() {
        // Just using a static port is too easy for Elgato, so we retrieve the (random?) port from the ws-info.json, just like the StreamDeck does...
        var wsInfoPath = getWsInfoPath();
        if (wsInfoPath == null) {
            return null;
        }
        try {
            var content = Files.readString(wsInfoPath);
            var mapper = JsonMapper.builderWithJackson2Defaults().build();
            var wsInfo = mapper.readValue(content, Map.class);
            var port = NumberUtils.toInt(Objects.toString(wsInfo.get("port")), DEFAULT_WAVELINK_PORT);
            return new WaveLinkEndpoint(port, Files.getLastModifiedTime(wsInfoPath).toMillis());
        } catch (Exception e) {
            log.warn("Failed to read WaveLink ws-info.json", e);
            return null;
        }
    }

    private int getWaveLinkPort() {
        var endpoint = readEndpoint();
        if (endpoint == null) {
            return DEFAULT_WAVELINK_PORT;
        }
        log.info("WaveLink port: {}", endpoint.port());
        return endpoint.port();
    }

    @Nullable
    private Path getWsInfoPath() {
        var userProfile = System.getenv("USERPROFILE");
        if (!StringUtils.isBlank(userProfile)) {
            return Path.of(userProfile, "AppData", "Local", "Packages", "Elgato.WaveLink_g54w8ztgkx496", "LocalState", "ws-info.json");
        }
        if (SystemUtils.IS_OS_MAC) {
            var macPath = Path.of(System.getProperty("user.home"), "Library", "Application Support", "Elgato", "WaveLink", "ws-info.json");
            return Files.exists(macPath) ? macPath : null;
        }
        return null;
    }
}
