package com.getpcpanel.integration.volume.platform;

import java.io.File;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;

import javax.annotation.Nullable;

import org.apache.commons.io.FilenameUtils;
import org.apache.commons.lang3.StringUtils;

public interface ISndCtrl {
    /** The device id that stands for the default microphone; a blank one is the default output. */
    String DEFAULT_INPUT = "defaultInput";

    /** The device of an app action that stands for whichever output is the default one at that moment; a blank one is every output. */
    String DEFAULT_OUTPUT = "default";

    /** The output an app action is limited to, {@link #DEFAULT_OUTPUT} being the default one now (null without one). */
    static @Nullable String outputOf(ISndCtrl sndCtrl, String device) {
        return DEFAULT_OUTPUT.equals(device) ? sndCtrl.defaultPlayer() : device;
    }

    /** Whether an app action for {@code device} is for every output. */
    static boolean everyOutput(@Nullable String device) {
        return StringUtils.isBlank(device) || "*".equals(device);
    }

    /** Whether an app action for {@code device} is for the session: it plays on that output, or the action is for every one. */
    static boolean playsOn(ISndCtrl sndCtrl, @Nullable String device, AudioSession session) {
        if (everyOutput(device)) {
            return true;
        }
        var output = outputOf(sndCtrl, device);
        return output != null && output.equals(session.deviceId());
    }

    Map<String, AudioDevice> getDevicesMap();

    Collection<AudioDevice> devices();

    Collection<AudioSession> getAllSessions();

    AudioDevice getDevice(String id);

    void setDeviceVolume(String deviceId, float volume);

    void muteDevice(String deviceId, MuteType mute);

    void setDefaultDevice(String deviceId);

    void setProcessVolume(String fileName, String device, float volume);

    /** One dial update for an ordered group; backends may share discovery within this call. */
    default void setProcessesVolume(Collection<String> fileNames, String device, float volume) {
        fileNames.forEach(name -> setProcessVolume(name, device, volume));
    }

    /**
     * Gives one session of the app {@code fileName} its level back. The default sets all the app's sessions; a backend that can
     * reach just this one is faster, which keeps short what is heard of a volume the app set itself.
     */
    default void restoreSessionVolume(AudioSession session, String fileName, String device, float volume) {
        setProcessVolume(fileName, device, volume);
    }

    /** Whether {@link #restoreSessionVolume} leaves the app's other sessions alone. */
    default boolean restoresOneSession() {
        return false;
    }

    /** Whether the session's volume is one PCPanel set a moment ago, rather than the app or the mixer. */
    default boolean isOwnVolume(AudioSession session) {
        return false;
    }

    void setFocusVolume(float volume);

    /**
     * The apps with sound, one entry per app, for choosing one: those playing first, then by name. System sounds are
     * left out. The default lists the apps with an audio session.
     */
    default List<AudioApp> audioApps() {
        return AudioApp.fromSessions(getAllSessions());
    }

    /**
     * The app in front.
     *
     * @param app   the app, named as {@link #audioApps()} names it once it has sound
     * @param names every name an App volume action may know it by
     */
    record FocusedApp(AudioApp app, Set<String> names) {
        /** {@code focus}, a program's name or path, as the one of {@code apps} it is, or else by its file name. */
        public static @Nullable FocusedApp of(@Nullable String focus, Collection<AudioApp> apps) {
            var name = FilenameUtils.getName(StringUtils.defaultString(focus));
            if (StringUtils.isBlank(name)) {
                return null;
            }
            var bare = StringUtils.removeEndIgnoreCase(name, ".exe");
            var app = apps.stream().filter(a -> StringUtils.removeEndIgnoreCase(a.name(), ".exe").equalsIgnoreCase(bare)).findFirst()
                          .orElseGet(() -> new AudioApp(name, bare, false));
            return new FocusedApp(app, Set.of(app.name()));
        }
    }

    /** The app in front, for putting it on a dial; null when none is known. */
    default @Nullable FocusedApp focusedApp() {
        return FocusedApp.of(getFocusApplication(), audioApps());
    }

    /**
     * Resolve the routing name and deferred OS action for one focus-volume request. Backends that
     * need a process identity can capture it here, so routing and application use the same target.
     * The default retains the existing platform focus-volume behavior.
     */
    default FocusedVolume focusedVolume(float volume) {
        return new FocusedVolume(getFocusApplication(), () -> setFocusVolume(volume));
    }

    record FocusedVolume(String application, Runnable apply) {
    }

    /**
     * Mutes or toggles mute for the currently focused application.
     */
    default void muteFocus(MuteType mute) {
        var focus = getFocusApplication();
        if (focus != null) {
            muteProcesses(Set.of(focus), mute);
        }
    }

    void muteProcesses(Set<String> fileName, MuteType mute);

    /**
     * Mutes the apps only where they play on {@code device}; blank or {@code *} is every device, as
     * {@link #muteProcesses(Set, MuteType)}. Platforms without per-device app sessions (macOS) ignore the device.
     */
    default void muteProcesses(Set<String> fileName, @Nullable String device, MuteType mute) {
        muteProcesses(fileName, mute);
    }

    String getFocusApplication();

    List<RunningApplication> getRunningApplications();

    /**
     * Re-reads the session list from the OS before it is handed out, for backends that maintain it from a
     * change stream rather than querying live. Called when the UI asks for the application list, so a picker
     * opened right after starting an app shows it even if the stream missed (or never delivered) the event —
     * "I have to restart PCPanel before a new app appears" is otherwise the only workaround (#151). No-op
     * where the list is already read on demand or the change notifications are in-process and reliable.
     */
    default void refreshRunningApplications() {
    }

    /**
     * Ordered label → value facts about the OS audio layer for the bug-report bundle: what is known, and
     * whether the mechanism that keeps it current is alive. Empty where nothing here can silently stop
     * working; the PulseAudio backend fills it in because its change stream is an external process (#151).
     */
    default Map<String, String> audioDiagnostics() {
        return Map.of();
    }

    /**
     * The apps that play sound from more than one of their processes, by executable name, with those processes' roles:
     * each role can be targeted on its own as {@code name|role}, see {@link AppRef}. Empty where the platform does
     * not tell an app's processes apart.
     */
    default Map<String, List<String>> sessionRoles() {
        return Map.of();
    }

    /** The device an action's device id stands for: a blank one is the default output, {@link #DEFAULT_INPUT} the default microphone. */
    String defaultDeviceOnEmpty(String deviceId);

    String defaultPlayer();

    String defaultRecorder();

    record RunningApplication(int pid, File file, String name) {
    }

    static ISndCtrl noOp() {
        return new ISndCtrl() {
            @Override public Map<String, AudioDevice> getDevicesMap() { return Map.of(); }
            @Override public Collection<AudioDevice> devices() { return List.of(); }
            @Override public Collection<AudioSession> getAllSessions() { return List.of(); }
            @Override public AudioDevice getDevice(String id) { return null; }
            @Override public void setDeviceVolume(String deviceId, float volume) {}
            @Override public void muteDevice(String deviceId, MuteType mute) {}
            @Override public void setDefaultDevice(String deviceId) {}
            @Override public void setProcessVolume(String fileName, String device, float volume) {}
            @Override public void setFocusVolume(float volume) {}
            @Override public void muteProcesses(Set<String> fileName, MuteType mute) {}
            @Override public String getFocusApplication() { return null; }
            @Override public List<RunningApplication> getRunningApplications() { return List.of(); }
            @Override public String defaultDeviceOnEmpty(String deviceId) { return deviceId; }
            @Override public String defaultPlayer() { return null; }
            @Override public String defaultRecorder() { return null; }
        };
    }
}
