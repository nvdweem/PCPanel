package com.getpcpanel.integration.volume.platform.linux;

import static com.getpcpanel.integration.volume.platform.linux.PulseAudioWrapper.volumeFtoI;
import static com.getpcpanel.integration.volume.platform.linux.PulseAudioWrapper.volumeItoF;

import java.io.File;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;

import javax.annotation.concurrent.GuardedBy;

import org.apache.commons.lang3.StringUtils;
import org.apache.commons.lang3.math.NumberUtils;

import javax.annotation.Nullable;

import com.getpcpanel.integration.IntegrationStateChanged.Source;
import com.getpcpanel.integration.StateChangedEvent;
import com.getpcpanel.integration.volume.platform.AudioApp;
import com.getpcpanel.integration.volume.platform.AudioDevice;
import com.getpcpanel.integration.volume.platform.AudioDeviceEvent;
import com.getpcpanel.integration.volume.platform.AudioSession;
import com.getpcpanel.integration.volume.platform.AudioSessionEvent;
import com.getpcpanel.integration.volume.platform.EventType;
import com.getpcpanel.integration.volume.platform.ISndCtrl;
import com.getpcpanel.integration.volume.platform.MuteType;
import com.getpcpanel.platform.process.LinuxProcessHelper;
import com.getpcpanel.platform.process.LinuxProcessHelper.ActiveWindow;
import com.getpcpanel.integration.volume.platform.linux.PulseAudioEventListener.LinuxDeviceChangedEvent;
import com.getpcpanel.integration.volume.platform.linux.PulseAudioEventListener.LinuxDeviceStateChangedEvent;
import com.getpcpanel.integration.volume.platform.linux.PulseAudioEventListener.LinuxSessionChangedEvent;
import com.getpcpanel.integration.volume.platform.linux.PulseAudioWrapper.InOutput;
import com.getpcpanel.integration.volume.platform.linux.PulseAudioWrapper.PactlTimeoutException;
import com.getpcpanel.integration.volume.platform.linux.PulseAudioWrapper.PulseAudioTarget;
import com.getpcpanel.platform.LinuxBuild;

import io.quarkus.runtime.StartupEvent;
import jakarta.annotation.PostConstruct;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Event;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Inject;
import lombok.extern.log4j.Log4j2;
import one.util.streamex.EntryStream;
import one.util.streamex.StreamEx;

@Log4j2
@ApplicationScoped
@LinuxBuild
class SndCtrlPulseAudio implements ISndCtrl {
    public static final String INPUT_PREFIX = "in_";
    @Inject PulseAudioWrapper cmd;
    @Inject LinuxProcessHelper processHelper;
    @Inject PulseAudioEventListener eventListener;
    @Inject PulseConnection pulse;
    @Inject Event<Object> eventBus;
    @GuardedBy("devices") private final Map<String, PulseAudioAudioDevice> devices = new HashMap<>();
    @GuardedBy("sessions") private final Set<PulseAudioAudioSession> sessions = new HashSet<>();

    @PostConstruct
    public void init() {
        initDevices(null);
        synchronized (sessions) {
            getSessionsFromCmd().ifPresent(sessions::addAll);
        }
    }

    public void onStart(@Observes StartupEvent ev) {
        Set<PulseAudioAudioSession> snapshot;
        synchronized (sessions) {
            snapshot = new HashSet<>(sessions);
        }
        snapshot.stream()
                .map(sess -> new AudioSessionEvent(sess, EventType.ADDED))
                .forEach(e -> eventBus.fire(e));
    }

    public void initDevices(@Observes @Nullable LinuxDeviceChangedEvent event) {
        List<AudioDeviceEvent> changed;
        boolean listChanged;
        synchronized (devices) {
            var found = getDevicesFromCmd();
            if (found.isEmpty()) {
                return;
            }
            var before = new HashMap<>(devices);
            devices.clear();
            StreamEx.of(found.get()).mapToEntry(AudioDevice::id, Function.identity()).into(devices);
            changed = StreamEx.ofValues(devices)
                              .filter(d -> before.containsKey(d.id()) && stateDiffers(before.get(d.id()), d))
                              .map(d -> new AudioDeviceEvent(d, EventType.CHANGED))
                              .toList();
            listChanged = !before.isEmpty() && !listed(before).equals(listed(devices));
        }
        // Fired outside the lock, like the session events below; the mute colors and "no volume jumps" read these.
        changed.forEach(e -> eventBus.fire(e));
        if (listChanged) {
            eventBus.fire(new StateChangedEvent(Source.audio));
        }
    }

    /** Which devices there are, what they are called and which are the defaults. */
    private static Map<String, List<Object>> listed(Map<String, PulseAudioAudioDevice> devices) {
        return EntryStream.of(devices).mapValues(d -> List.<Object>of(StringUtils.defaultString(d.name()), d.isDefault())).toMap();
    }

    private static boolean stateDiffers(AudioDevice a, AudioDevice b) {
        return volumeFtoI(a.volume()) != volumeFtoI(b.volume()) || a.muted() != b.muted();
    }

    private final AtomicBoolean deviceStateRefreshPending = new AtomicBoolean();
    private final ExecutorService deviceStateRefresh = Executors.newSingleThreadExecutor(r -> {
        var t = new Thread(r, "pactl-device-state");
        t.setDaemon(true);
        return t;
    });

    /**
     * A device's volume or mute changed. A turning Device-volume dial causes one of these per write, so they are
     * coalesced: while a re-read is queued, more changes need no re-read of their own.
     */
    public void onDeviceStateChanged(@Observes LinuxDeviceStateChangedEvent event) {
        if (deviceStateRefreshPending.compareAndSet(false, true)) {
            deviceStateRefresh.execute(() -> {
                deviceStateRefreshPending.set(false);
                initDevices(null);
            });
        }
    }

    public void initSessions(@Observes @Nullable LinuxSessionChangedEvent event) {
        List<AudioSessionEvent> events;
        boolean differs;
        synchronized (sessions) {
            var found = getSessionsFromCmd();
            if (found.isEmpty()) {
                return;
            }
            var prevByIndex = StreamEx.of(sessions).mapToEntry(PulseAudioAudioSession::index).invert().toMap();
            sessions.clear();
            sessions.addAll(found.get());
            var currByIndex = StreamEx.of(sessions).mapToEntry(PulseAudioAudioSession::index).invert().toMap();

            var removed = StreamEx.of(prevByIndex.values()).remove(sessions::contains);
            var added = StreamEx.of(sessions).remove(prevByIndex.values()::contains);
            var changed = getChangedStream(prevByIndex, currByIndex);

            events = added.map(sess -> new AudioSessionEvent(sess, EventType.ADDED))
                          .append(removed.map(sess -> new AudioSessionEvent(sess, EventType.REMOVED)))
                          .append(changed.map(sess -> new AudioSessionEvent(sess, EventType.CHANGED)))
                          .toList();
            differs = events.isEmpty() && !shown(prevByIndex).equals(shown(currByIndex));
        }
        // Fired after the lock is released, like the initial-state notification above. An observer is
        // foreign code: MuteColorService takes its own monitor and then calls back into getAllSessions,
        // so firing from inside `sessions` inverts the lock order and deadlocks against any thread that
        // already holds MuteColorService. That is reachable from the focus poller, which only fires when
        // the focused app changes -- so it stayed hidden wherever the focused window never resolved.
        events.forEach(e -> eventBus.fire(e));
        if (differs) { // a change no event of its own tells, such as one we wrote ourselves or a new title
            eventBus.fire(new StateChangedEvent(Source.audio));
        }
    }

    /** What templates and lights read of each stream. */
    private static Map<Integer, List<Object>> shown(Map<Integer, PulseAudioAudioSession> sessions) {
        return EntryStream.of(sessions).mapValues(s -> List.<Object>of(volumeFtoI(s.volume()), s.muted(), StringUtils.defaultString(s.title()))).toMap();
    }

    /**
     * Every stream that changed, not only the one the list was read again for: the list is replaced as a whole, so the
     * event of a stream whose change is already in it finds no difference any more.
     */
    private StreamEx<PulseAudioAudioSession> getChangedStream(Map<Integer, PulseAudioAudioSession> prevs, Map<Integer, PulseAudioAudioSession> currents) {
        return StreamEx.ofValues(currents).filter(current -> {
            var prev = prevs.get(current.index());
            return prev != null && !(volumeUnchanged(current.index(), prev, current) && prev.muted() == current.muted());
        });
    }

    @Override
    public boolean isOwnVolume(AudioSession session) {
        return session instanceof PulseAudioAudioSession pulse && selfWrites.wrote(pulse.index(), volumeFtoI(pulse.volume()), System.nanoTime());
    }

    /**
     * A volume we wrote ourselves is not a change worth reporting. {@code setVolumeNoTrigger} already
     * updates the cached session so the usual diff sees nothing, but that only holds while the pactl
     * event for a write arrives before the next one is issued. Turning a dial breaks that: writes go out
     * every few milliseconds and their events land tens of milliseconds later, so the diff compares a
     * stale cached value against an already-newer one, calls it a change, and force-volume re-asserts the
     * position of whichever App-volume dial also targets that process -- fighting the dial mid-sweep.
     */
    private boolean volumeUnchanged(int sessionId, PulseAudioAudioSession prev, PulseAudioAudioSession current) {
        var currentVolume = volumeFtoI(current.volume());
        return volumeFtoI(prev.volume()) == currentVolume
                || selfWrites.wrote(sessionId, currentVolume, System.nanoTime());
    }

    @Override
    public Map<String, AudioDevice> getDevicesMap() {
        synchronized (devices) {
            return new HashMap<>(devices);
        }
    }

    @Override
    public Collection<AudioDevice> devices() {
        synchronized (devices) {
            return StreamEx.ofValues(devices).select(AudioDevice.class).toSet();
        }
    }

    @Override
    public Collection<AudioSession> getAllSessions() {
        synchronized (sessions) {
            return allSessions().select(AudioSession.class).toSet();
        }
    }

    @Override
    public AudioDevice getDevice(String id) {
        synchronized (devices) {
            return devices.get(id);
        }
    }

    @Override
    public void setDeviceVolume(String deviceId, float volume) {
        if (DEFAULT_INPUT.equals(deviceId)) {
            cmd.setDeviceVolume(false, PulseAudioWrapper.DEFAULT_DEVICE, volume);
            return;
        }
        cmd.setDeviceVolume(isOutput(deviceId), deviceIdx(deviceId), volume);
    }

    @Override
    public void muteDevice(String deviceId, MuteType mute) {
        if (DEFAULT_INPUT.equals(deviceId)) {
            cmd.muteDevice(false, PulseAudioWrapper.DEFAULT_DEVICE, mute);
            return;
        }
        cmd.muteDevice(isOutput(deviceId), deviceIdx(deviceId), mute);
    }

    @Override
    public void setDefaultDevice(String deviceId) {
        PulseAudioAudioDevice device;
        synchronized (devices) {
            device = devices.get(deviceId);
        }
        if (device == null)
            return;
        cmd.setDefaultDevice(isOutput(deviceId), device.index());
        // Read the new default back at once: a "cycle default device" pressed again before pactl subscribe reports
        // the change must continue from this device, not from the one before it.
        initDevices(null);
    }

    @Override
    public void setProcessVolume(String fileName, @Nullable String device, float volume) {
        // Blank or "*" is every output, as on Windows; otherwise only the app's streams on that output.
        var anyDevice = ISndCtrl.everyOutput(device);
        var output = anyDevice ? null : ISndCtrl.outputOf(this, device);
        Set<PulseAudioAudioSession> todo;
        synchronized (sessions) {
            todo = allSessions().filter(s -> matches(s, fileName) && (anyDevice || output != null && output.equals(s.deviceId()))).toSet();
        }
        todo.forEach(s -> setSessionVolume(s, volume));
    }

    @Override
    public void restoreSessionVolume(AudioSession session, String fileName, @Nullable String device, float volume) {
        if (session instanceof PulseAudioAudioSession pulse) {
            setSessionVolume(pulse, volume);
        }
    }

    @Override
    public boolean restoresOneSession() {
        return true;
    }

    @Override
    public void setFocusVolume(float volume) {
        var window = processHelper.getActiveWindow().orElse(null);
        if (window == null) {
            log.debug("Focus volume: no active window resolved (no window tool available, or nothing focused)");
            return;
        }
        Set<PulseAudioAudioSession> todo;
        synchronized (sessions) {
            todo = allSessions().filter(s -> matchesWindow(s, window)).toSet();
        }
        if (log.isDebugEnabled()) {
            logFocusMatch(window, todo);
        }
        todo.forEach(s -> setSessionVolume(s, volume));
    }

    private final SelfWriteGuard selfWrites = new SelfWriteGuard();

    /**
     * The volumes this process recently wrote, per session index, so an event caused by our own write can
     * be told apart from a real external change. Values rather than a single "expected" slot, because a
     * dial sweep issues many writes before their events arrive, and they can arrive out of order.
     */
    static final class SelfWriteGuard {
        private static final long TTL_NANOS = TimeUnit.MILLISECONDS.toNanos(750);

        private record SelfWrite(int volume, long atNanos) {
        }

        private final Map<Integer, Queue<SelfWrite>> byIndex = new ConcurrentHashMap<>();

        void record(int index, int volume, long now) {
            byIndex.computeIfAbsent(index, k -> new ConcurrentLinkedQueue<>()).add(new SelfWrite(volume, now));
            prune(now);
        }

        boolean wrote(int index, int volume, long now) {
            var writes = byIndex.get(index);
            return writes != null && StreamEx.of(writes).anyMatch(w -> w.volume() == volume && isLive(w, now));
        }

        private void prune(long now) {
            byIndex.values().forEach(q -> q.removeIf(w -> !isLive(w, now)));
            byIndex.values().removeIf(Queue::isEmpty);
        }

        private static boolean isLive(SelfWrite write, long now) {
            return now - write.atNanos() <= TTL_NANOS;
        }
    }

    private void setSessionVolume(PulseAudioAudioSession session, float volume) {
        var differs = volumeFtoI(session.volume()) != volumeFtoI(volume);
        session.setVolumeNoTrigger(volume); // Prevent sending the volume when 'force volume' is enabled
        selfWrites.record(session.index(), volumeFtoI(volume), System.nanoTime());
        cmd.setSessionVolume(session.index(), volume);
        if (differs) {
            eventBus.fire(new StateChangedEvent(Source.audio));
        }
    }

    /**
     * Logs both sides of the focus-volume match so a "the knob does nothing" report (#88) is debuggable
     * from a single log: the identifiers resolved for the focused window, and every candidate stream with
     * its match keys (pid / portal app id / title / executable) and whether it matched. Enable with
     * {@code quarkus.log.category."com.getpcpanel".level=DEBUG} (or the env var
     * {@code QUARKUS_LOG_CATEGORY__COM_GETPCPANEL__LEVEL=DEBUG}).
     */
    private void logFocusMatch(ActiveWindow window, Set<PulseAudioAudioSession> matched) {
        Set<PulseAudioAudioSession> all;
        synchronized (sessions) {
            all = new HashSet<>(sessions);
        }
        log.debug("Focus volume: window pid={} process={} flatpakAppId={} windowClass={} windowName={}; match identifiers={}",
                window.pid(), window.process(), window.flatpakAppId(), window.windowClass(), window.windowName(), window.identifiers());
        for (var s : all) {
            log.debug("  candidate stream idx={} pid={} portalAppId={} title={} executable={} -> {}",
                    s.index(), s.pid(), s.portalAppId(), s.title(), s.executable().getName(),
                    matched.contains(s) ? "MATCH" : "no match");
        }
        if (matched.isEmpty()) {
            log.debug("Focus volume: NO stream matched the focused window (pid={}) - nothing controlled; see candidates above", window.pid());
        }
    }

    /**
     * A stream belongs to the focused window if its producing process is the window's process, or one of the
     * window's identifiers matches its name. The pid check is the robust path for Proton/Wine games, where the
     * name never lines up: the window's process is reported as {@code MainThrd} and the stream's binary as
     * {@code wine64-preloader}, yet the stream's {@code application.process.id} equals the window pid (#96). The
     * name check ({@link #matchesAny}) remains the fallback for cases where the two pids live in different
     * namespaces. Both pids must be real (>0) so two metadata-less entries can't collide on a sentinel.
     */
    static boolean matchesWindow(PulseAudioAudioSession s, ActiveWindow window) {
        return (s.pid() > 0 && s.pid() == window.pid()) || matchesAny(s, window.identifiers());
    }

    @Override
    public void muteProcesses(Set<String> fileName, MuteType mute) {
        muteProcesses(fileName, null, mute);
    }

    @Override
    public void muteProcesses(Set<String> fileName, @Nullable String device, MuteType mute) {
        // Blank or "*" is every output, as for App volume; otherwise only the app's streams on that output.
        var anyDevice = ISndCtrl.everyOutput(device);
        var output = anyDevice ? null : ISndCtrl.outputOf(this, device);
        Set<PulseAudioAudioSession> todo;
        synchronized (sessions) {
            todo = allSessions().filter(s -> matchesAny(s, fileName) && (anyDevice || output != null && output.equals(s.deviceId()))).toSet();
        }
        todo.forEach(s -> cmd.muteSession(s.index(), mute));
    }

    /**
     * A PulseAudio session matches a binding query against its executable name, its title, or its portal app id
     * (#88, #92) - see {@link AudioSession#matches} for the rule and {@link PulseAudioAudioSession#matchKeys} for
     * the identifiers.
     */
    static boolean matches(PulseAudioAudioSession s, @Nullable String query) {
        return s.matches(query);
    }

    private static boolean matchesAny(PulseAudioAudioSession s, Collection<String> queries) {
        return StreamEx.of(queries).anyMatch(q -> matches(s, q));
    }

    @Override
    public @Nullable String getFocusApplication() {
        return processHelper.getActiveWindow().map(ActiveWindow::primaryIdentifier).orElse(null);
    }

    @Override
    public @Nullable FocusedApp focusedApp() {
        return processHelper.getActiveWindow().map(window -> {
            synchronized (sessions) {
                return focusedApp(window, allSessions().toList());
            }
        }).orElse(null);
    }

    /** The app of {@code window}: by its stream's name when it has sound, as that can differ from the window's. */
    static @Nullable FocusedApp focusedApp(ActiveWindow window, Collection<PulseAudioAudioSession> sessions) {
        var streams = AudioApp.fromSessions(StreamEx.of(sessions).filter(s -> matchesWindow(s, window)).toList());
        var known = streams.isEmpty() ? FocusedApp.of(window.primaryIdentifier(), streams) : new FocusedApp(streams.getFirst(), Set.of());
        return known == null ? null : new FocusedApp(known.app(),
                StreamEx.of(known.app().name(), window.process(), window.flatpakAppId(), window.windowClass()).filter(StringUtils::isNotBlank).toSet());
    }

    /**
     * The session set is maintained from the {@code pactl subscribe} stream. That stream is a child process
     * reached through a pipe (and, in the Flatpak, through {@code flatpak-spawn --host} as well), so it can
     * die without anything else noticing, leaving the picker on a stale list. Re-querying costs one
     * {@code pactl list} and only happens when the picker is opened, so pay it there rather than trusting the
     * stream. {@link #initSessions} fires the usual added/removed events, so the rest of the UI catches up too.
     *
     * <p>Note this is robustness, not a cure for "my app isn't in the list": what this backend can enumerate
     * at all is audio streams, so a program that isn't currently playing has nothing to find, no matter how
     * often we re-read (see {@link #getRunningApplications()}).
     */
    @Override
    public void refreshRunningApplications() {
        initSessions(null);
    }

    @Override
    public Map<String, String> audioDiagnostics() {
        var out = new LinkedHashMap<String, String>();
        out.put("pulse protocol", pulse == null ? "off" : pulse.state());
        out.put("change stream", eventListener.healthSummary());
        synchronized (sessions) {
            out.put("audio sessions", String.valueOf(sessions.size()));
        }
        synchronized (devices) {
            out.put("audio devices", String.valueOf(devices.size()));
        }
        return out;
    }

    /**
     * <strong>Audio streams only</strong>, which is a different set from the one the Windows backend returns:
     * there it is every running process. A program that is open but silent has no PulseAudio/PipeWire stream
     * and so cannot appear here, and one that stops playing disappears again — which is what "I have to
     * restart PCPanel before my app shows up under Add app" actually is (#151); the restart only coincides
     * with a moment when more programs happen to be making sound.
     */
    @Override
    public List<RunningApplication> getRunningApplications() {
        synchronized (sessions) {
            return allSessions().map(s -> new RunningApplication(0, s.executable(), runningAppName(s))).toList();
        }
    }

    /**
     * The selector display name doubles as the binding query, so it must be non-blank and something {@link #matches}
     * accepts (executable name / title / portal app id). Flatpak/metadata-sparse sink-inputs (e.g. Discord Canary,
     * Spotify) carry no application.process.binary, so the executable defaults to "/" and its name is blank - fall back
     * to the session title (application.name/portal id/media.name) so the app both shows a name in the selector and can
     * actually be bound (#71, #92).
     */
    static String runningAppName(PulseAudioAudioSession s) {
        return StringUtils.firstNonBlank(s.executable().getName(), s.title(), s.portalAppId());
    }

    @Override
    public @Nullable String defaultDeviceOnEmpty(String deviceId) {
        if (DEFAULT_INPUT.equals(deviceId)) {
            return defaultRecorder();
        }
        // As on Windows: no device (or "default") is the default output, so its level and mute state can be read.
        if (StringUtils.isNotBlank(deviceId) && !"default".equals(deviceId)) {
            return deviceId;
        }
        return defaultPlayer();
    }

    @Override
    public @Nullable String defaultPlayer() {
        synchronized (devices) {
            return StreamEx.ofValues(devices).findFirst(PulseAudioAudioDevice::isDefaultOutput).map(AudioDevice::id).orElse(null);
        }
    }

    @Override
    public @Nullable String defaultRecorder() {
        synchronized (devices) {
            return StreamEx.ofValues(devices).findFirst(PulseAudioAudioDevice::isDefaultInput).map(AudioDevice::id).orElse(null);
        }
    }

    /** Empty when pactl timed out: the caller keeps what it knows rather than reporting everything as gone. */
    private Optional<Set<PulseAudioAudioDevice>> getDevicesFromCmd() {
        try {
            return Optional.of(StreamEx.of(cmd.devices()).mapPartial(this::toDevice).toSet());
        } catch (PactlTimeoutException e) {
            log.warn("{}; keeping the known audio devices", e.getMessage());
            return Optional.empty();
        }
    }

    private Optional<PulseAudioAudioDevice> toDevice(PulseAudioTarget pa) {
        var isOutput = pa.type() == InOutput.output;
        var name = pa.metas().get("Name");
        if (StringUtils.isBlank(name)) {
            return Optional.empty();
        }
        var device = new PulseAudioAudioDevice(eventBus, pa.index(), pa.metas().get("Description"), (isOutput ? "" : INPUT_PREFIX) + pa.metas().get("Name"), pa.isDefault(), isOutput);
        device.state(extractVolume(pa), isMuted(pa));
        return Optional.of(device);
    }

    /** Empty when pactl timed out: the caller keeps what it knows rather than reporting every stream as removed. */
    private Optional<Set<PulseAudioAudioSession>> getSessionsFromCmd() {
        try {
            return Optional.of(StreamEx.of(cmd.getSessions()).map(this::toSession).toSet());
        } catch (PactlTimeoutException e) {
            log.warn("{}; keeping the known audio sessions", e.getMessage());
            return Optional.empty();
        }
    }

    PulseAudioAudioSession toSession(PulseAudioTarget pa) {
        var props = pa.properties();
        var portalAppId = StringUtils.trimToNull(props.get("pipewire.access.portal.app_id"));
        // Some streams (notably Flatpak Spotify >= 1.2.86) expose no application.name / process.binary at all -
        // fall back to the portal app id, then media.name, so the session keeps a usable, bindable title (#92).
        var title = StringUtils.firstNonBlank(props.get("application.name"), portalAppId, props.get("media.name"));
        return new PulseAudioAudioSession(eventBus,
                pa.index(),
                NumberUtils.toInt(props.get("application.process.id"), -1),
                new File(props.getOrDefault("application.process.binary", "/")),
                title,
                "", extractVolume(pa), isMuted(pa),
                portalAppId,
                sinkName(NumberUtils.toInt(pa.metas().get("Sink"), -1)))
                .corked("yes".equalsIgnoreCase(StringUtils.trim(pa.metas().get("Corked"))));
    }

    static boolean isMuted(PulseAudioTarget pa) {
        return "yes".equalsIgnoreCase(StringUtils.trim(pa.metas().get("Mute")));
    }

    /** The id of the output with this index, which for an output is its PulseAudio name. */
    @Nullable
    private String sinkName(int index) {
        synchronized (devices) {
            return StreamEx.ofValues(devices).findFirst(d -> d.isOutput() && d.index() == index).map(AudioDevice::id).orElse(null);
        }
    }

    float extractVolume(PulseAudioTarget pa) {
        var volumeStr = pa.metas().getOrDefault("Volume", "mono: 0 / 0% / -inf dB");
        var outputParts = volumeStr.split(":", 2);
        if (outputParts.length < 2) {
            return 0;
        }
        var volumeParts = outputParts[1].split("/");
        if (volumeParts.length == 0) {
            return 0;
        }
        return volumeItoF(NumberUtils.toInt(StringUtils.trimToEmpty(volumeParts[0])));
    }

    private int deviceIdx(String deviceId) {
        if (StringUtils.isBlank(deviceId)) {
            return PulseAudioWrapper.DEFAULT_DEVICE;
        }
        synchronized (devices) {
            return Optional.ofNullable(devices.get(deviceId)).map(PulseAudioAudioDevice::index).orElse(PulseAudioWrapper.NO_OP_IDX);
        }
    }

    private static boolean isOutput(String deviceId) {
        return !StringUtils.startsWith(deviceId, INPUT_PREFIX);
    }

    private StreamEx<PulseAudioAudioSession> allSessions() {
        synchronized (sessions) {
            var sessionsCopy = new HashSet<>(sessions);
            return StreamEx.of(sessionsCopy).distinct();
        }
    }
}
