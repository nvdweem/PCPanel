package com.getpcpanel.integration.volume.platform.osx;

import static com.getpcpanel.integration.volume.platform.osx.CoreAudioWrapper.PROP_DEFAULT_INPUT_DEVICE;
import static com.getpcpanel.integration.volume.platform.osx.CoreAudioWrapper.PROP_DEFAULT_OUTPUT_DEVICE;
import static com.getpcpanel.integration.volume.platform.osx.CoreAudioWrapper.PROP_DEVICES;
import static com.getpcpanel.integration.volume.platform.osx.CoreAudioWrapper.PROP_MUTE;
import static com.getpcpanel.integration.volume.platform.osx.CoreAudioWrapper.PROP_VOLUME_SCALAR;
import static com.getpcpanel.integration.volume.platform.osx.CoreAudioWrapper.SCOPE_GLOBAL;
import static com.getpcpanel.integration.volume.platform.osx.CoreAudioWrapper.SCOPE_INPUT;
import static com.getpcpanel.integration.volume.platform.osx.CoreAudioWrapper.SCOPE_OUTPUT;
import static com.getpcpanel.integration.volume.platform.osx.CoreAudioWrapper.SCOPE_WILDCARD;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

import javax.annotation.Nullable;
import javax.annotation.concurrent.GuardedBy;

import org.apache.commons.lang3.StringUtils;

import com.getpcpanel.integration.IntegrationStateChanged.Source;
import com.getpcpanel.integration.StateChangedEvent;
import com.getpcpanel.integration.volume.platform.AudioDevice;
import com.getpcpanel.integration.volume.platform.AudioApp;
import com.getpcpanel.integration.volume.platform.AudioDeviceEvent;
import com.getpcpanel.integration.volume.platform.AudioSession;
import com.getpcpanel.integration.volume.platform.EventType;
import com.getpcpanel.integration.volume.platform.ISndCtrl;
import com.getpcpanel.integration.volume.platform.MuteType;
import com.getpcpanel.platform.MacBuild;
import com.getpcpanel.platform.process.OsxProcessHelper;

import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Event;
import lombok.RequiredArgsConstructor;
import lombok.extern.log4j.Log4j2;
import one.util.streamex.StreamEx;

/**
 * macOS sound control backed by CoreAudio. Controls device volume/mute and default devices.
 * Per-application volume/mute (including focus volume) uses CoreAudio process taps via
 * {@link OsxProcessTapService} on macOS 14.4+; macOS has no per-application sessions, so
 * {@link #getAllSessions()} stays empty.
 */
@Log4j2
@ApplicationScoped
@MacBuild
@RequiredArgsConstructor
class SndCtrlOsx implements ISndCtrl {
    private static final String DEFAULT = "default";
    private static final List<String> SYSTEM_APP_PREFIXES = List.of("/System/Library/", "/System/Cryptexes/", "/usr/libexec/");
    private static final Comparator<RunningApplication> APP_ORDER = Comparator.comparing(RunningApplication::name, String.CASE_INSENSITIVE_ORDER);
    private final CoreAudioWrapper wrapper;
    private final OsxProcessHelper processHelper;
    private final OsxProcessTapService tapService;
    private final Event<Object> eventBus;
    @GuardedBy("devices") private final Map<String, OsxAudioDevice> devices = new HashMap<>();
    @GuardedBy("devices") private final Map<Integer, List<CoreAudioWrapper.ListenerHandle>> deviceListeners = new HashMap<>();
    // The handles strongly reference the JNA callbacks; without them JNA's WeakHashMap lets the GC collect the
    // callback while CoreAudio still holds the function pointer.
    private final List<CoreAudioWrapper.ListenerHandle> systemListeners = new ArrayList<>();

    @PostConstruct
    public void init() {
        systemListeners.add(wrapper.addListener(CoreAudioLib.kAudioObjectSystemObject, PROP_DEVICES, SCOPE_GLOBAL, this::initDevices));
        systemListeners.add(wrapper.addListener(CoreAudioLib.kAudioObjectSystemObject, PROP_DEFAULT_OUTPUT_DEVICE, SCOPE_GLOBAL, this::defaultOutputChanged));
        systemListeners.add(wrapper.addListener(CoreAudioLib.kAudioObjectSystemObject, PROP_DEFAULT_INPUT_DEVICE, SCOPE_GLOBAL, this::initDevices));
        systemListeners.removeIf(Objects::isNull);
        initDevices();
    }

    @PreDestroy
    public void destroy() {
        systemListeners.forEach(wrapper::removeListener);
        systemListeners.clear();
    }

    private void defaultOutputChanged() {
        tapService.defaultOutputChanged();
        initDevices();
    }

    private void initDevices() {
        var events = new ArrayList<AudioDeviceEvent>();
        boolean defaultChanged;
        synchronized (devices) {
            var prev = new HashMap<>(devices);
            devices.clear();
            for (var device : wrapper.getDevices()) {
                devices.put(device.uid(), new OsxAudioDevice(eventBus, device));
            }

            var currentIds = StreamEx.ofValues(devices).map(OsxAudioDevice::deviceId).toSet();
            StreamEx.ofKeys(deviceListeners).remove(currentIds::contains).toList()
                    .forEach(id -> deviceListeners.remove(id).forEach(wrapper::removeListener));
            StreamEx.of(currentIds).remove(deviceListeners::containsKey).forEach(this::addDeviceListeners);

            StreamEx.ofValues(prev).remove(d -> devices.containsKey(d.id())).forEach(d -> events.add(new AudioDeviceEvent(d, EventType.REMOVED)));
            StreamEx.ofValues(devices).forEach(current -> {
                var previous = prev.get(current.id());
                if (previous == null) {
                    events.add(new AudioDeviceEvent(current, EventType.ADDED));
                } else if (previous.volume() != current.volume() || previous.muted() != current.muted()) {
                    events.add(new AudioDeviceEvent(current, EventType.CHANGED));
                }
            });
            defaultChanged = StreamEx.ofValues(devices).anyMatch(d -> prev.containsKey(d.id()) && prev.get(d.id()).isDefault() != d.isDefault());
        }
        events.forEach(eventBus::fire);
        if (defaultChanged) {
            eventBus.fire(new StateChangedEvent(Source.audio));
        }
        log.trace("Devices initialized: {}", devices());
    }

    private void addDeviceListeners(int deviceId) {
        var handles = new ArrayList<CoreAudioWrapper.ListenerHandle>();
        handles.add(wrapper.addListener(deviceId, PROP_VOLUME_SCALAR, SCOPE_WILDCARD, () -> refreshDevice(deviceId)));
        handles.add(wrapper.addListener(deviceId, PROP_MUTE, SCOPE_WILDCARD, () -> refreshDevice(deviceId)));
        handles.removeIf(Objects::isNull);
        deviceListeners.put(deviceId, handles);
    }

    private void refreshDevice(int deviceId) {
        List<OsxAudioDevice> matching;
        synchronized (devices) {
            matching = StreamEx.ofValues(devices).filter(d -> d.deviceId() == deviceId).toList();
        }
        for (var device : matching) {
            var scope = device.isOutput() ? SCOPE_OUTPUT : SCOPE_INPUT;
            var volume = wrapper.getVolume(deviceId, scope);
            var muted = wrapper.getMute(deviceId, scope);
            device.updateState(volume == null ? device.volume() : volume, muted == null ? device.muted() : muted);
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
            // Stable order for the UI: outputs first, then by name. A value-hashed Set reshuffles whenever a volume changes.
            return StreamEx.ofValues(devices).select(AudioDevice.class)
                           .sorted(Comparator.comparing(AudioDevice::isInput).thenComparing(AudioDevice::name, String.CASE_INSENSITIVE_ORDER))
                           .toCollection(LinkedHashSet::new);
        }
    }

    @Override
    public Collection<AudioSession> getAllSessions() {
        return List.of();
    }

    @Override
    public AudioDevice getDevice(String id) {
        synchronized (devices) {
            return devices.get(id);
        }
    }

    @Override
    public void setDeviceVolume(String deviceId, float volume) {
        var device = resolveDevice(deviceId);
        if (device == null) {
            log.debug("No device found for '{}', not setting volume", deviceId);
            return;
        }
        wrapper.setVolume(device.deviceId(), device.isOutput() ? SCOPE_OUTPUT : SCOPE_INPUT, volume);
    }

    @Override
    public void muteDevice(String deviceId, MuteType mute) {
        var device = resolveDevice(deviceId);
        if (device == null) {
            log.debug("No device found for '{}', not muting", deviceId);
            return;
        }
        var scope = device.isOutput() ? SCOPE_OUTPUT : SCOPE_INPUT;
        wrapper.setMute(device.deviceId(), scope, mute.convert(wrapper.getMute(device.deviceId(), scope)));
    }

    @Override
    public void setDefaultDevice(String deviceId) {
        var device = resolveDevice(deviceId);
        if (device == null) {
            log.debug("No device found for '{}', not setting default", deviceId);
            return;
        }
        wrapper.setDefaultDevice(device.deviceId(), device.isOutput());
    }

    @Override
    public void setProcessVolume(String fileName, @Nullable String device, float volume) {
        setProcessesVolume(List.of(fileName), device, volume);
    }

    @Override
    public void setProcessesVolume(Collection<String> fileNames, @Nullable String device, float volume) {
        if (fileNames.isEmpty()) {
            return;
        }
        var timed = log.isDebugEnabled();
        var started = timed ? System.nanoTime() : 0;
        // Fresh for each command, shared only by its targets: never reuse focus/coalition data
        // across dial updates, where apps and their audio helpers may have changed lifetime.
        var apps = processHelper.listApps();
        if (apps.isEmpty()) {
            var processes = fallbackProcesses();
            for (var fileName : fileNames) {
                fallbackPids(fileName, processes).forEach(pid -> tapService.setVolume(pid, volume));
            }
        } else {
            for (var fileName : fileNames) {
                matchingApps(fileName, apps).forEach(app -> tapService.setApplicationVolume(app.pid(), resolveAudioPids(app), volume));
            }
        }
        if (timed) {
            log.debug("App volume: targets={} gain={} finished in {} ms", fileNames, volume, (System.nanoTime() - started) / 1_000_000.0);
        }
    }

    @Override
    public void setFocusVolume(float volume) {
        focusedVolume(volume).apply().run();
    }

    @Override
    public FocusedVolume focusedVolume(float volume) {
        var timed = log.isDebugEnabled();
        var started = timed ? System.nanoTime() : 0;
        var front = processHelper.getFrontmostApp();
        var identity = front == null ? null : ProcessIdentity.find(front.pid());
        return new FocusedVolume(focusApplication(front), () -> {
            // Checked before and after the app listing: skip the listing for an app that is gone, and never act on
            // a PID reused while LaunchServices answered.
            if (identity == null || !identity.equals(ProcessIdentity.find(identity.pid()))) {
                return;
            }
            var app = focusedApp(front);
            if (!identity.equals(ProcessIdentity.find(identity.pid()))) {
                return;
            }
            tapService.setApplicationVolume(app.pid(), resolveAudioPids(app), volume);
            if (timed) {
                log.debug("Focus volume: pid={} gain={} finished in {} ms", app.pid(), volume, (System.nanoTime() - started) / 1_000_000.0);
            }
        });
    }

    private @Nullable OsxProcessHelper.RunningApp focusedRunningApp() {
        var front = processHelper.getFrontmostApp();
        if (front == null || front.pid() <= 0) {
            return null;
        }
        return focusedApp(front);
    }

    private OsxProcessHelper.RunningApp focusedApp(OsxProcessHelper.FrontmostApp front) {
        return processHelper.listApps().stream()
                .filter(app -> app.pid() == front.pid())
                .findFirst()
                .orElseGet(() -> new OsxProcessHelper.RunningApp(front.pid(), front.name(), front.executablePath(),
                        "Foreground", front.bundleId(), Set.of()));
    }

    @Override
    public void muteFocus(MuteType mute) {
        var app = focusedRunningApp();
        if (app != null) {
            muteApp(app, mute);
        }
    }

    @Override
    public void muteProcesses(Set<String> fileNames, MuteType mute) {
        var apps = processHelper.listApps();
        if (apps.isEmpty()) {
            var processes = fallbackProcesses();
            for (var fileName : fileNames) {
                fallbackPids(fileName, processes).forEach(pid -> tapService.mute(pid, mute));
            }
        } else {
            for (var fileName : fileNames) {
                matchingApps(fileName, apps).forEach(app -> muteApp(app, mute));
            }
        }
    }

    void muteApp(OsxProcessHelper.RunningApp app, MuteType mute) {
        tapService.muteApplication(app.pid(), resolveAudioPids(app), mute);
    }

    /** PIDs whose application name or executable matches, including any audio-producing coalition processes. */
    List<Integer> pidsFor(String fileName) {
        var apps = processHelper.listApps();
        if (apps.isEmpty()) {
            return fallbackPids(fileName, fallbackProcesses());
        }
        return matchingApps(fileName, apps).stream().flatMap(app -> audioPidsFor(app).stream()).distinct().toList();
    }

    private static List<Integer> fallbackPids(String fileName, List<RunningApplication> processes) {
        var baseName = new File(fileName).getName();
        return processes.stream().filter(app -> matchesFallbackApp(app, fileName, baseName))
                .map(RunningApplication::pid).toList();
    }

    List<Integer> audioPidsFor(OsxProcessHelper.RunningApp app) {
        var pids = resolveAudioPids(app);
        tapService.restoreApplicationMute(app.pid(), pids);
        return pids;
    }

    private List<Integer> resolveAudioPids(OsxProcessHelper.RunningApp app) {
        var self = ProcessHandle.current().pid();
        if (app.pid() == self) {
            return List.of();
        }
        var pids = new LinkedHashSet<Integer>();
        pids.add(app.pid());
        for (var childPid : app.coalitionPids()) {
            if (childPid != self && childPid != app.pid() && wrapper.translatePidToProcessObject(childPid) != 0) {
                pids.add(childPid);
            }
        }
        return new ArrayList<>(pids);
    }

    private static List<OsxProcessHelper.RunningApp> matchingApps(String fileName, List<OsxProcessHelper.RunningApp> apps) {
        var baseName = new File(fileName).getName();
        return apps.stream().filter(OsxProcessHelper.RunningApp::foreground)
                .filter(app -> matchesApp(app, fileName, baseName)).toList();
    }

    private static boolean isWebApp(@Nullable String executablePath) {
        return executablePath != null && executablePath.contains("/Web App.app/");
    }

    private static boolean matchesApp(OsxProcessHelper.RunningApp app, String fileName, String baseName) {
        if (StringUtils.isNotBlank(app.bundleId()) && app.bundleId().equalsIgnoreCase(fileName)) {
            return true;
        }
        if (isWebApp(app.executablePath())) {
            return app.name().equalsIgnoreCase(fileName) || app.name().equalsIgnoreCase(baseName);
        }
        return app.name().equalsIgnoreCase(fileName)
                || app.name().equalsIgnoreCase(baseName)
                || new File(app.executablePath()).getName().equalsIgnoreCase(baseName)
                || app.executablePath().equalsIgnoreCase(fileName);
    }

    private static boolean matchesFallbackApp(RunningApplication app, String fileName, String baseName) {
        if (isWebApp(app.file().getPath())) {
            return app.name().equalsIgnoreCase(fileName) || app.name().equalsIgnoreCase(baseName);
        }
        return app.name().equalsIgnoreCase(fileName)
                || app.name().equalsIgnoreCase(baseName)
                || app.file().getName().equalsIgnoreCase(baseName)
                || app.file().getPath().equalsIgnoreCase(fileName);
    }

    @Override
    public String getFocusApplication() {
        return focusApplication(processHelper.getFrontmostApp());
    }

    /** By the app's name, which App volume goes by here, rather than its executable; {@link #audioApps()} names it the same. */
    @Override
    public @Nullable FocusedApp focusedApp() {
        var app = processHelper.getFrontmostApp();
        return app == null ? null : FocusedApp.of(StringUtils.defaultIfBlank(app.name(), appName(app.executablePath())), List.of());
    }

    private static String focusApplication(@Nullable OsxProcessHelper.FrontmostApp app) {
        if (app == null) {
            return "";
        }
        if (isWebApp(app.executablePath())) {
            return StringUtils.firstNonBlank(app.name(), app.executablePath(), "");
        }
        return StringUtils.firstNonBlank(app.executablePath(), app.name(), "");
    }

    @Override
    public List<RunningApplication> getRunningApplications() {
        var apps = StreamEx.of(processHelper.listApps())
                           .filter(OsxProcessHelper.RunningApp::foreground)
                           .map(app -> new RunningApplication(app.pid(), new File(app.executablePath()), StringUtils.defaultIfBlank(app.name(), appName(app.executablePath()))))
                           .sorted(APP_ORDER)
                           .toList();
        if (!apps.isEmpty()) {
            return apps;
        }
        return fallbackProcesses();
    }

    /**
     * The foreground apps that have an audio presence (their own process, or one in their coalition, is known to the
     * HAL), playing when one of those runs output now.
     */
    @Override
    public List<AudioApp> audioApps() {
        var self = ProcessHandle.current().pid();
        var apps = StreamEx.of(processHelper.listApps())
                           .filter(OsxProcessHelper.RunningApp::foreground)
                           .remove(app -> app.pid() == self)
                           .mapPartial(app -> {
                               var objects = StreamEx.of(resolveAudioPids(app)).mapToInt(wrapper::translatePidToProcessObject).filter(o -> o != 0).toArray();
                               if (objects.length == 0) {
                                   return Optional.<AudioApp>empty();
                               }
                               var playing = Arrays.stream(objects).anyMatch(wrapper::isRunningOutput);
                               var name = StringUtils.defaultIfBlank(app.name(), appName(app.executablePath()));
                               return Optional.of(new AudioApp(name, name, playing));
                           })
                           .toList();
        return AudioApp.sorted(apps);
    }

    private List<RunningApplication> fallbackProcesses() {
        return StreamEx.of(ProcessHandle.allProcesses())
                       .mapPartial(ph -> ph.info().command().map(cmd -> new RunningApplication((int) ph.pid(), new File(cmd), appName(cmd))))
                       .filter(app -> app.file().getPath().contains(".app/Contents/MacOS/"))
                       .remove(app -> StreamEx.of(SYSTEM_APP_PREFIXES).anyMatch(app.file().getPath()::startsWith))
                       .sorted(APP_ORDER)
                       .toList();
    }

    @Override
    public String defaultDeviceOnEmpty(String deviceId) {
        if (DEFAULT_INPUT.equals(deviceId)) {
            return defaultRecorder();
        }
        if (StringUtils.isNotBlank(deviceId) && !StringUtils.equals(DEFAULT, deviceId)) {
            return deviceId;
        }
        return StringUtils.defaultString(defaultPlayer());
    }

    @Override
    public @Nullable String defaultPlayer() {
        synchronized (devices) {
            return StreamEx.ofValues(devices).findFirst(OsxAudioDevice::defaultOutput).map(AudioDevice::id).orElse(null);
        }
    }

    @Override
    public @Nullable String defaultRecorder() {
        synchronized (devices) {
            return StreamEx.ofValues(devices).findFirst(OsxAudioDevice::defaultInput).map(AudioDevice::id).orElse(null);
        }
    }

    private @Nullable OsxAudioDevice resolveDevice(@Nullable String deviceId) {
        synchronized (devices) {
            if (StringUtils.isBlank(deviceId) || DEFAULT.equals(deviceId)) {
                return StreamEx.ofValues(devices).findFirst(OsxAudioDevice::defaultOutput).orElse(null);
            }
            if (DEFAULT_INPUT.equals(deviceId)) {
                return StreamEx.ofValues(devices).findFirst(OsxAudioDevice::defaultInput).orElse(null);
            }
            return devices.get(deviceId);
        }
    }

    private static String appName(String command) {
        var file = new File(command);
        for (var parent = file.getParentFile(); parent != null; parent = parent.getParentFile()) {
            if (parent.getName().endsWith(".app")) {
                return StringUtils.removeEnd(parent.getName(), ".app");
            }
        }
        return file.getName();
    }
}
