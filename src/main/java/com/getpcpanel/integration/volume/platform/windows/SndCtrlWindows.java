package com.getpcpanel.integration.volume.platform.windows;

import java.io.File;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Consumer;
import java.util.function.Predicate;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import javax.annotation.concurrent.GuardedBy;

import org.apache.commons.lang3.StringUtils;

import com.getpcpanel.integration.IntegrationStateChanged.Source;
import com.getpcpanel.integration.StateChangedEvent;
import com.getpcpanel.integration.volume.platform.AppRef;
import com.getpcpanel.integration.volume.platform.AudioDevice;
import com.getpcpanel.integration.volume.platform.AudioDeviceEvent;
import com.getpcpanel.integration.volume.platform.AudioReadyEvent;
import com.getpcpanel.integration.volume.platform.AudioSession;
import com.getpcpanel.integration.volume.platform.AudioSessionEvent;
import com.getpcpanel.integration.volume.platform.DataFlow;
import com.getpcpanel.integration.volume.platform.EventType;
import com.getpcpanel.integration.volume.platform.ISndCtrl;
import com.getpcpanel.integration.volume.platform.MuteType;
import com.getpcpanel.integration.volume.platform.Role;
import com.getpcpanel.platform.WindowsBuild;
import com.getpcpanel.profile.WindowFocusChangedEvent;
import com.getpcpanel.util.io.ExtractUtil;

import jakarta.annotation.PostConstruct;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Event;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Inject;
import lombok.RequiredArgsConstructor;
import lombok.extern.log4j.Log4j2;
import one.util.streamex.EntryStream;
import one.util.streamex.StreamEx;

@Log4j2
@ApplicationScoped
@WindowsBuild
@SuppressWarnings("unused") // Methods are called from JNI
public class SndCtrlWindows implements ISndCtrl {
    @Inject ExtractUtil extractUtil;
    @Inject Event<Object> eventBus;
    @GuardedBy("defaults") private final Map<DefaultFor, String> defaults = new HashMap<>();
    @GuardedBy("devices") private final Map<String, WindowsAudioDevice> devices = new HashMap<>();
    /**
     * The bus every event raised from a JNI callback goes through. The DLL makes those calls holding
     * its global audio lock, so observers must not run on that thread — see {@link CallbackEventBus}.
     */
    @Nullable private CallbackEventBus callbackEvents;
    /** Executable name -&gt; the process roles it has had a session in, see {@link #sessionRoles}. */
    @GuardedBy("rolesSeen") private final Map<String, Set<String>> rolesSeen = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);

    @PostConstruct
    public void init() {
        callbackEvents = new CallbackEventBus(eventBus);
        loadLibrary();
        SndCtrlNative.start(this);
    }

    /**
     * Called by the DLL once it has listed the devices and their sessions and takes calls. It builds that on a thread
     * of its own, so until now a volume set from here reached nothing.
     */
    public void audioReady() {
        if (hasAudioPolicyConfigFactory()) {
            log.info("AudioPolicyConfigFactory is available");
        } else {
            log.warn("AudioPolicyConfigFactory is not available");
        }
        fireEvent(new AudioReadyEvent());
    }

    boolean hasAudioPolicyConfigFactory() {
        return SndCtrlNative.instance.hasAudioPolicyConfigFactory();
    }

    private void loadLibrary() {
        try {
            System.loadLibrary("SndCtrl");
            log.warn("Debugging? Loading SndCtrl from the path.");
        } catch (Throwable e) {
            try {
                System.load(extractUtil.extractAndDeleteOnExit("SndCtrl.dll").toString());
            } catch (Throwable ex) {
                log.error("Unable to load sndctrl, volume options will be disabled", ex);
            }
        }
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
            return Collections.unmodifiableCollection(devices.values());
        }
    }

    @Override
    public Collection<AudioSession> getAllSessions() {
        synchronized (devices) {
            return StreamEx.ofValues(devices).flatCollection(ad -> ad.getSessions().values()).distinct(AudioSession::pid).select(AudioSession.class).toSet();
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
        var deviceOrDefault = defaultDeviceOnEmpty(deviceId);
        if (deviceOrDefault == null && DEFAULT_INPUT.equals(deviceId)) {
            return; // no microphone is connected
        }
        log.trace("Set device volume to {} for {}", volume, deviceOrDefault);
        SndCtrlNative.instance.setDeviceVolume(deviceOrDefault, volume);
    }

    @Override
    public void muteDevice(String deviceId, MuteType mute) {
        var deviceOrDefault = defaultDeviceOnEmpty(deviceId);
        AudioDevice device;
        synchronized (devices) {
            device = devices.get(deviceOrDefault);
        }
        if (device == null) {
            log.warn("No device found for {}", deviceOrDefault);
            return;
        }

        log.trace("Mute device {}", deviceOrDefault);
        SndCtrlNative.instance.muteDevice(deviceOrDefault, mute.convert(device.muted()));
    }

    @Override
    public void setDefaultDevice(String deviceId) {
        log.trace("Set default device to {}", deviceId);
        SndCtrlNative.instance.setDefaultDevice(deviceId, DataFlow.dfAll.ordinal(), Role.roleMultimedia.ordinal());
    }

    /**
     * Switches the {@code flow}/{@code role} default to the device {@code deviceRef} points at. Blank
     * leaves that default alone, so an action can set only the pairs it cares about.
     */
    public void setDefaultDevice(String deviceRef, DataFlow flow, Role role) {
        setDefaultDevice(deviceRef, null, flow, role);
    }

    /** As {@link #setDefaultDevice(String, DataFlow, Role)}, trying {@code deviceName} when {@code deviceRef} matches no connected device. */
    public void setDefaultDevice(String deviceRef, @Nullable String deviceName, DataFlow flow, Role role) {
        if (StringUtils.isBlank(deviceRef)) {
            return;
        }
        String deviceId;
        synchronized (devices) {
            deviceId = resolveDeviceRef(devices.values(), deviceRef, flow);
            if (deviceId == null && StringUtils.isNotBlank(deviceName)) {
                deviceId = resolveDeviceRef(devices.values(), deviceName, flow);
            }
        }
        if (deviceId == null) {
            log.warn("No connected {} device matches '{}', leaving the {} default alone", flow, deviceRef, role);
            return;
        }
        applyDefaultDevice(deviceId, flow, role);
    }

    /**
     * Resolves a stored device reference to the endpoint id of a connected device on {@code flow}.
     *
     * <p>A reference is either an endpoint id or part of a device's name. Names are matched loosely on
     * purpose: Windows numbers a device by the order it was enumerated ("Speakers (2- USB Audio)"), so
     * that number changes on re-plug and an action keyed to the full name would stop working. Matching
     * on "USB Audio" — or on "Yeti" for a microphone — keeps it pointing at the same hardware.
     *
     * <p>The exact matches are tried first so a name that is also a prefix of a longer one still selects
     * its own device: "Headset" picks "Headset" rather than "Headset Earphone (3- Wireless)".
     */
    @Nullable
    static String resolveDeviceRef(Collection<? extends AudioDevice> candidates, String deviceRef, DataFlow flow) {
        var onFlow = StreamEx.of(candidates).filter(d -> d.dataflow() == flow).toList();
        for (var matcher : List.<Predicate<AudioDevice>>of(
                d -> StringUtils.equals(d.id(), deviceRef),
                d -> StringUtils.equalsIgnoreCase(d.name(), deviceRef),
                d -> StringUtils.containsIgnoreCase(d.name(), deviceRef))) {
            var match = StreamEx.of(onFlow).findFirst(matcher);
            if (match.isPresent()) {
                return match.get().id();
            }
        }
        return null;
    }

    /** The DLL call behind {@link #setDefaultDevice(String, DataFlow, Role)}, as its own seam. */
    void applyDefaultDevice(String deviceId, DataFlow flow, Role role) {
        SndCtrlNative.instance.setDefaultDevice(deviceId, flow.ordinal(), role.ordinal());
    }

    /**
     * Runs {@code action} for each resolved target with the {@link #devices} monitor <b>released</b>.
     *
     * <p>Every action here enters {@code SndCtrl.dll}, and the DLL holds its own {@code g_audioMutex}
     * while calling back up into {@link #deviceAdded} / {@link #deviceRemoved} — both of which take that
     * monitor. Entering the DLL while holding it therefore forms an AB-BA cycle with the DLL's
     * notification thread and both park forever. The damage is not confined to audio: every dial and
     * button is executed by the single command-dispatch thread, so one such hang silently kills all
     * hardware control until the application is restarted. Resolve targets under the lock; call out
     * from outside it.
     */
    private static <T> void callNativeForEach(List<T> targets, Consumer<T> action) {
        targets.forEach(action);
    }

    @Override
    public void setProcessVolume(String fileName, String device, float volume) {
        // No device (the default, "All devices" in the editor) means the app on every output, as on Linux and macOS and as App mute
        // does: apps often play elsewhere than the default device (Wave Link routes a browser to its Browsers
        // device). Only an explicit device - or "default", the default output - limits it.
        var everywhere = StringUtils.isBlank(device) || "*".equals(device);
        var deviceId = defaultDeviceOnEmpty(device);
        List<WindowsAudioSession> targets;
        synchronized (devices) {
            targets = StreamEx.ofValues(devices)
                    // deviceId is null until the first default-device callback arrives, and stays null
                    // while the machine has no default playback device; no device matches either way.
                    .filter(d -> (everywhere && d.dataflow() == DataFlow.dfRender) || !everywhere && StringUtils.equals(deviceId, d.id()))
                    .flatCollection(d -> d.getSessions().values())
                    .filter(s -> names(s, List.of(fileName), false))
                    .toList();
        }
        callNativeForEach(targets, s -> setProcessVolume(s, volume));
    }

    public void setProcessVolume(WindowsAudioSession session, float volume) {
        log.trace("Setting volume to {} for {}", volume, session);
        SndCtrlNative.instance.setProcessVolume(session.device().id(), session.pid(), volume);
    }

    @Override
    public void setFocusVolume(float volume) {
        SndCtrlNative.instance.setFocusVolume(volume);
    }

    @Override
    public void muteProcesses(Set<String> fileName, MuteType mute) {
        muteProcesses(fileName, null, mute);
    }

    @Override
    public void muteProcesses(Set<String> fileName, @Nullable String device, MuteType mute) {
        // No device is every device; "default" (as App volume saves it) is the current default output.
        var everywhere = StringUtils.isBlank(device) || "*".equals(device);
        var deviceId = everywhere ? null : defaultDeviceOnEmpty(device);
        List<WindowsAudioSession> targets;
        synchronized (devices) {
            targets = StreamEx.ofValues(devices).filter(d -> everywhere || StringUtils.equals(deviceId, d.id())).flatCollection(d -> d.getSessions().values())
                    .filter(s -> names(s, fileName, true))
                    .toList();
        }
        callNativeForEach(targets, s -> muteProcess(s, mute));
    }

    /**
     * Whether one of {@code refs} names the session: "System Sounds" for that session, else the file name (or full path,
     * where {@code paths}) of its app or of its own process (the two differ for a WebView2 one), narrowed to a process
     * role by a {@code name|role} reference.
     */
    private static boolean names(WindowsAudioSession session, Collection<String> refs, boolean paths) {
        for (var text : refs) {
            var ref = AppRef.parse(text);
            if (StringUtils.equalsIgnoreCase(ref.name(), AudioSession.SYSTEM)) {
                if (session.isSystemSounds()) {
                    return true;
                }
                continue;
            }
            if (ref.accepts(session.role()) && (namesFile(ref.name(), session.executable(), paths) || namesFile(ref.name(), session.ownExecutable(), paths))) {
                return true;
            }
        }
        return false;
    }

    private static boolean namesFile(String name, @Nullable File executable, boolean paths) {
        return executable != null && (StringUtils.equalsIgnoreCase(name, executable.getName()) || paths && StringUtils.equalsIgnoreCase(name, executable.getAbsolutePath()));
    }

    /**
     * The roles each app has played sound from since PCPanel started, by executable name, for the apps with more than
     * one: those can be targeted per role. Kept after a session ends, as an app's sessions come and go (a call ends,
     * a sound has played) while an action is being set up.
     */
    @Override
    public Map<String, List<String>> sessionRoles() {
        rememberRoles();
        synchronized (rolesSeen) {
            return EntryStream.of(rolesSeen).filterValues(roles -> roles.size() > 1).mapValues(roles -> List.copyOf(roles)).toMap();
        }
    }

    public void onSession(@Observes AudioSessionEvent event) {
        if (event.eventType() == EventType.ADDED) {
            rememberRoles();
        }
    }

    private void rememberRoles() {
        List<WindowsAudioSession> sessions;
        synchronized (devices) {
            sessions = StreamEx.ofValues(devices).flatCollection(d -> d.getSessions().values()).toList();
        }
        for (var session : sessions) {
            if (session.executable() == null || session.isSystemSounds()) {
                continue;
            }
            var role = session.role();
            synchronized (rolesSeen) {
                rolesSeen.computeIfAbsent(session.executable().getName(), name -> new TreeSet<>()).add(role);
            }
        }
    }

    @Override
    public Map<String, String> audioDiagnostics() {
        var out = new LinkedHashMap<String, String>();
        List<WindowsAudioSession> sessions;
        synchronized (devices) {
            out.put("audio devices", String.valueOf(devices.size()));
            sessions = StreamEx.ofValues(devices).flatCollection(d -> d.getSessions().values()).toList();
        }
        out.put("audio sessions", String.valueOf(sessions.size()));
        for (var session : StreamEx.of(sessions).sortedBy(s -> s.title() + s.pid())) {
            var executable = session.executable() == null ? session.title() : session.executable().getName();
            out.put("session " + executable + " pid " + session.pid() + " on " + session.device().name(),
                    "role " + session.role() + ", volume " + Math.round(session.volume() * 100) + (session.muted() ? ", muted" : ""));
        }
        return out;
    }

    public void muteProcess(WindowsAudioSession session, MuteType muted) {
        log.trace("Muting session {}", session);
        SndCtrlNative.instance.muteSession(session.device().id(), session.pid(), muted.convert(session.muted()));
    }

    @Override
    public String getFocusApplication() {
        return SndCtrlNative.instance.getFocusApplication();
    }

    @Override
    public List<RunningApplication> getRunningApplications() {
        return ProcessHelper.getRunningApplications();
    }

    @Override
    public String defaultDeviceOnEmpty(String deviceId) {
        if (DEFAULT_INPUT.equals(deviceId)) {
            return defaultRecorder();
        }
        if (StringUtils.isNotBlank(deviceId) && !StringUtils.equals("default", deviceId)) {
            return deviceId;
        }
        return defaultPlayer();
    }

    @Override
    public String defaultPlayer() {
        synchronized (defaults) {
            return defaults.get(DefaultFor.mediaPlayback);
        }
    }

    @Override
    public String defaultRecorder() {
        synchronized (defaults) {
            return defaults.get(DefaultFor.mediaRecord);
        }
    }

    /** Called by a {@code SndCtrl.dll} that does not report the hardware name. */
    public AudioDevice deviceAdded(String name, String id, float volume, boolean muted, int dataFlow) {
        return deviceAdded(name, id, null, volume, muted, dataFlow);
    }

    public AudioDevice deviceAdded(String name, String id, @Nullable String interfaceName, float volume, boolean muted, int dataFlow) {
        var result = new WindowsAudioDevice(eventBus, callbackEvents, name, id, StringUtils.trimToNull(interfaceName)).volume(volume).muted(muted).dataflow(DataFlow.from(dataFlow));
        synchronized (devices) {
            devices.put(id, result);
        }
        log.trace("Device added: {}", result);

        fireEvent(new AudioDeviceEvent(result, EventType.ADDED));
        return result;
    }

    void fireEvent(Object result) {
        CallbackEventBus.fire(callbackEvents, result);
    }

    public void deviceRemoved(String id) {
        log.trace("Device removed: {}", id);
        AudioDevice removed;
        synchronized (devices) {
            removed = devices.remove(id);
        }
        if (removed != null) {
            fireEvent(new AudioDeviceEvent(removed, EventType.REMOVED));
        }
    }

    public void setDefaultDevice(String id, int dataFlow, int role) {
        String before;
        synchronized (defaults) {
            before = defaults.put(DefaultFor.of(dataFlow, role), id);
        }
        log.trace("Default changed: {}: {}", DefaultFor.of(dataFlow, role), id);
        if (!StringUtils.equals(before, id)) {
            fireEvent(new StateChangedEvent(Source.audio));
        }
    }

    public void focusChanged(String to) {
        log.trace("Focus changed to {}", to);
        fireEvent(new WindowFocusChangedEvent(to));
    }

    public Map<DefaultFor, String> getDefaults() {
        synchronized (defaults) {
            return new HashMap<>(defaults);
        }
    }

    public boolean setDeviceForProcess(int pid, @Nonnull DataFlow flow, @Nullable String deviceId) {
        return SndCtrlNative.instance.setPersistedDefaultAudioEndpoint(pid, flow.ordinal(), deviceId);
    }

    public Set<Integer> getPidsFor(String process) {
        synchronized (devices) {
            return StreamEx.ofValues(devices).flatCollection(d -> d.getSessions().values())
                           .filter(s -> s.executable() != null && StringUtils.containsIgnoreCase(s.executable().getAbsolutePath(), process))
                           .map(AudioSession::pid)
                           .toImmutableSet();
        }
    }

    /**
     * What Windows knows of the endpoint {@code deviceId}, also when it is no longer present. Empty when Windows does
     * not know it, or the loaded {@code SndCtrl.dll} cannot tell.
     */
    public Optional<KnownEndpoint> describeEndpoint(String deviceId) {
        String description;
        try {
            description = SndCtrlNative.instance.describeEndpoint(deviceId);
        } catch (LinkageError e) {
            log.debug("SndCtrl.dll cannot describe endpoints", e);
            return Optional.empty();
        }
        return parseDescription(description);
    }

    /** Reads "name, interface name, data flow", one per line, as {@link SndCtrlNative#describeEndpoint} answers. */
    static Optional<KnownEndpoint> parseDescription(@Nullable String description) {
        var fields = StringUtils.defaultString(description).split("\n", -1);
        if (fields.length != 3 || StringUtils.isBlank(fields[0])) {
            return Optional.empty();
        }
        try {
            return Optional.of(new KnownEndpoint(fields[0], StringUtils.trimToNull(fields[1]), DataFlow.from(Integer.parseInt(fields[2].trim())), 0, 0));
        } catch (RuntimeException e) {
            return Optional.empty();
        }
    }

    @RequiredArgsConstructor
    public enum DefaultFor {
        mediaPlayback(DataFlow.dfRender.ordinal(), Role.roleMultimedia.ordinal()),
        mediaRecord(DataFlow.dfCapture.ordinal(), Role.roleMultimedia.ordinal()),
        communicationPlayback(DataFlow.dfRender.ordinal(), Role.roleCommunications.ordinal()),
        communicationRecord(DataFlow.dfCapture.ordinal(), Role.roleCommunications.ordinal());

        @Nullable
        public static DefaultFor of(DataFlow dataFlow, Role role) {
            return of(dataFlow.ordinal(), role.ordinal());
        }

        @Nullable
        public static DefaultFor of(int dataFlow, int role) {
            return StreamEx.of(values()).findFirst(d -> d.dataFlow == dataFlow && d.role == role).orElse(null);
        }

        private final int dataFlow;
        private final int role;
    }
}
