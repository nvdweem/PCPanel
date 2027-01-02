package com.getpcpanel.integration.volume.platform.osx;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import javax.annotation.Nullable;

import com.getpcpanel.platform.MacBuild;
import com.sun.jna.Memory;
import com.sun.jna.Native;
import com.sun.jna.platform.mac.CoreFoundation;
import com.sun.jna.ptr.ByteByReference;
import com.sun.jna.ptr.IntByReference;

import jakarta.annotation.PostConstruct;
import jakarta.enterprise.context.ApplicationScoped;
import lombok.extern.log4j.Log4j2;

/**
 * Friendly wrapper around the CoreAudio HAL. All volumes are scalar 0..1, matching {@link com.getpcpanel.integration.volume.platform.ISndCtrl}.
 */
@Log4j2
@ApplicationScoped
@MacBuild
public class CoreAudioWrapper {
    // Accessed lazily (not via a static field) so this bean class stays build-time-initializable:
    // CoreAudioLib.INSTANCE runs Native.load in its own initializer, which must happen at run time.
    private static CoreAudioLib ca() {
        return CoreAudioLib.INSTANCE;
    }

    private static final int SYSTEM_OBJECT = CoreAudioLib.kAudioObjectSystemObject;
    private static final int ELEMENT_MAIN = 0;
    private static final int ELEMENT_WILDCARD = 0xFFFFFFFF;
    static final int SCOPE_GLOBAL = fourcc("glob");
    static final int SCOPE_OUTPUT = fourcc("outp");
    static final int SCOPE_INPUT = fourcc("inpt");
    static final int SCOPE_WILDCARD = fourcc("****");
    static final int PROP_DEVICES = fourcc("dev#");
    static final int PROP_DEFAULT_INPUT_DEVICE = fourcc("dIn ");
    static final int PROP_DEFAULT_OUTPUT_DEVICE = fourcc("dOut");
    static final int PROP_NAME = fourcc("lnam");
    static final int PROP_DEVICE_UID = fourcc("uid ");
    static final int PROP_STREAMS = fourcc("stm#");
    static final int PROP_VOLUME_SCALAR = fourcc("volm");
    static final int PROP_MUTE = fourcc("mute");
    private static final int PROP_RUN_LOOP = fourcc("rnlp");
    static final int PROP_SLEEPING_IS_ALLOWED = fourcc("slep");
    private static final int PROP_TRANSLATE_PID_TO_PROCESS_OBJECT = fourcc("id2p");
    private static final int PROP_PROCESS_IS_RUNNING_OUTPUT = fourcc("piro");
    private static final int PROP_PROCESS_OBJECTS = fourcc("prs#");
    private static final int PROP_PROCESS_PID = fourcc("ppid");
    private static final int PROP_PROCESS_BUNDLE_ID = fourcc("pbid");
    private static final int PROP_PROCESS_DEVICES = fourcc("pdv#");
    private static final int PROP_NOMINAL_SAMPLE_RATE = fourcc("nsrt");
    private static final int PROP_DEVICE_IS_ALIVE = fourcc("livn");
    private static final int PROP_PREFERRED_STEREO_CHANNELS = fourcc("dch2");
    private static final int[] FALLBACK_CHANNELS = { 1, 2 };

    private final Set<String> warnedMissingControls = ConcurrentHashMap.newKeySet();

    /** The process that plays alert sounds and interface sounds. */
    private static final String SYSTEM_SOUNDS = "com.apple.systemsoundserverd";
    public static final String INPUT_SUFFIX = ":input";

    /**
     * One entry per flow: a CoreAudio device with both input and output streams produces two entries
     * (the input entry id is suffixed with {@link #INPUT_SUFFIX}), mirroring the Windows endpoint model.
     */
    public record CoreAudioDevice(int id, String uid, String name, boolean output, float volume, boolean muted, boolean isDefault) {
    }

    public record ListenerHandle(int objectId, CoreAudioLib.AudioObjectPropertyAddress address, CoreAudioLib.AudioObjectPropertyListenerProc proc) {
    }

    @PostConstruct
    public void init() {
        // Move HAL notifications off the main run loop to CoreAudio's own thread
        try (var data = new Memory(Native.POINTER_SIZE)) {
            data.setPointer(0, null);
            var status = ca().AudioObjectSetPropertyData(SYSTEM_OBJECT, address(PROP_RUN_LOOP, SCOPE_GLOBAL, ELEMENT_MAIN), 0, null, (int) data.size(), data);
            if (status != 0) {
                log.debug("Unable to set CoreAudio run loop ({})", status);
            }
        }
        // A process tap's aggregate device keeps its IO running after the tapped app goes quiet, and coreaudiod holds
        // an idle-sleep assertion for running IO. The tapped app holds its own assertion while it plays, so the Mac
        // still stays awake for playing audio; PCPanel's re-render alone must not keep it awake.
        try (var data = new Memory(Integer.BYTES)) {
            data.setInt(0, 1);
            var status = ca().AudioObjectSetPropertyData(SYSTEM_OBJECT, address(PROP_SLEEPING_IS_ALLOWED, SCOPE_GLOBAL, ELEMENT_MAIN), 0, null, (int) data.size(), data);
            if (status != 0) {
                log.warn("Unable to allow idle sleep during audio IO ({}), per-app volume may keep the Mac awake", status);
            }
        }
    }

    public List<CoreAudioDevice> getDevices() {
        var defaultOutput = getDefaultDevice(true);
        var defaultInput = getDefaultDevice(false);
        var result = new ArrayList<CoreAudioDevice>();
        for (var deviceId : getDeviceIds()) {
            result.addAll(toDevices(deviceId, defaultOutput, defaultInput));
        }
        return result;
    }

    private List<CoreAudioDevice> toDevices(int deviceId, int defaultOutput, int defaultInput) {
        var uid = getString(deviceId, PROP_DEVICE_UID);
        if (uid == null) {
            return List.of();
        }
        var hasOutput = streamCount(deviceId, SCOPE_OUTPUT) > 0;
        var hasInput = streamCount(deviceId, SCOPE_INPUT) > 0;
        var name = getString(deviceId, PROP_NAME);
        if (name == null) {
            name = uid;
        }
        var result = new ArrayList<CoreAudioDevice>(2);
        if (hasOutput) {
            result.add(new CoreAudioDevice(deviceId, uid, name,
                    true, volumeOrZero(deviceId, SCOPE_OUTPUT), isMuted(deviceId, SCOPE_OUTPUT), deviceId == defaultOutput));
        }
        if (hasInput) {
            result.add(new CoreAudioDevice(deviceId, uid + INPUT_SUFFIX, hasOutput ? name + " (Input)" : name,
                    false, volumeOrZero(deviceId, SCOPE_INPUT), isMuted(deviceId, SCOPE_INPUT), deviceId == defaultInput));
        }
        return result;
    }

    private float volumeOrZero(int deviceId, int scope) {
        var volume = getVolume(deviceId, scope);
        return volume == null ? 0 : volume;
    }

    private boolean isMuted(int deviceId, int scope) {
        return Boolean.TRUE.equals(getMute(deviceId, scope));
    }

    public int[] getDeviceIds() {
        return getObjects(SYSTEM_OBJECT, PROP_DEVICES, SCOPE_GLOBAL);
    }

    /** The audio objects a property lists; empty when it can't be read. */
    private static int[] getObjects(int objectId, int selector, int scope) {
        var address = address(selector, scope, ELEMENT_MAIN);
        var size = new IntByReference();
        var status = ca().AudioObjectGetPropertyDataSize(objectId, address, 0, null, size);
        if (status != 0 || size.getValue() == 0) {
            return new int[0];
        }
        try (var data = new Memory(size.getValue())) {
            status = ca().AudioObjectGetPropertyData(objectId, address, 0, null, size, data);
            if (status != 0) {
                log.debug("Unable to list audio objects ({})", status);
                return new int[0];
            }
            return data.getIntArray(0, size.getValue() / 4);
        }
    }

    public int getDefaultDevice(boolean output) {
        var address = address(output ? PROP_DEFAULT_OUTPUT_DEVICE : PROP_DEFAULT_INPUT_DEVICE, SCOPE_GLOBAL, ELEMENT_MAIN);
        try (var data = new Memory(4)) {
            var size = new IntByReference(4);
            var status = ca().AudioObjectGetPropertyData(SYSTEM_OBJECT, address, 0, null, size, data);
            if (status != 0) {
                log.warn("Unable to determine default {} device ({})", output ? "output" : "input", status);
                return 0;
            }
            return data.getInt(0);
        }
    }

    /** The HAL process object for a PID (the handle the process-tap API taps), or 0 when the process has no audio presence. */
    public int translatePidToProcessObject(int pid) {
        try (var qualifier = new Memory(4); var data = new Memory(4)) {
            qualifier.setInt(0, pid);
            var size = new IntByReference(4);
            var status = ca().AudioObjectGetPropertyData(SYSTEM_OBJECT, address(PROP_TRANSLATE_PID_TO_PROCESS_OBJECT, SCOPE_GLOBAL, ELEMENT_MAIN), 4, qualifier, size, data);
            return status == 0 ? data.getInt(0) : 0;
        }
    }

    /** Whether a HAL process object plays sound right now (its output IO runs). */
    public boolean isRunningOutput(int processObject) {
        try (var data = new Memory(4)) {
            var size = new IntByReference(4);
            var status = ca().AudioObjectGetPropertyData(processObject, address(PROP_PROCESS_IS_RUNNING_OUTPUT, SCOPE_GLOBAL, ELEMENT_MAIN), 0, null, size, data);
            return status == 0 && data.getInt(0) != 0;
        }
    }

    /**
     * A process CoreAudio knows.
     *
     * @param playing whether its output runs now; a player that is paused may keep it running
     * @param outputs the output devices it uses, only looked up while it plays
     */
    public record AudioProcess(int object, int pid, boolean playing, Set<Integer> outputs) {
    }

    /** The processes with an audio presence, without PCPanel itself and macOS's own sound effects. */
    public List<AudioProcess> audioProcesses() {
        var self = ProcessHandle.current().pid();
        var result = new ArrayList<AudioProcess>();
        for (var object : getObjects(SYSTEM_OBJECT, PROP_PROCESS_OBJECTS, SCOPE_GLOBAL)) {
            var pid = getInt(object, PROP_PROCESS_PID, SCOPE_GLOBAL, ELEMENT_MAIN);
            if (pid == null || pid == self) {
                continue;
            }
            var playing = isRunningOutput(object) && !SYSTEM_SOUNDS.equals(getString(object, PROP_PROCESS_BUNDLE_ID));
            var outputs = new HashSet<Integer>();
            if (playing) {
                for (var device : getObjects(object, PROP_PROCESS_DEVICES, SCOPE_OUTPUT)) {
                    outputs.add(device);
                }
            }
            result.add(new AudioProcess(object, pid, playing, outputs));
        }
        return result;
    }

    /** The sample rate a device runs at, or 0 when it can't be read or the device is gone. */
    public double liveSampleRate(int deviceId) {
        var alive = getInt(deviceId, PROP_DEVICE_IS_ALIVE, SCOPE_GLOBAL, ELEMENT_MAIN);
        if (alive == null || alive == 0) {
            return 0;
        }
        try (var data = new Memory(Double.BYTES)) {
            var size = new IntByReference(Double.BYTES);
            var status = ca().AudioObjectGetPropertyData(deviceId, address(PROP_NOMINAL_SAMPLE_RATE, SCOPE_GLOBAL, ELEMENT_MAIN), 0, null, size, data);
            return status == 0 ? data.getDouble(0) : 0;
        }
    }

    @Nullable
    public String deviceUid(int deviceId) {
        return getString(deviceId, PROP_DEVICE_UID);
    }

    public void setDefaultDevice(int deviceId, boolean output) {
        var address = address(output ? PROP_DEFAULT_OUTPUT_DEVICE : PROP_DEFAULT_INPUT_DEVICE, SCOPE_GLOBAL, ELEMENT_MAIN);
        try (var data = new Memory(4)) {
            data.setInt(0, deviceId);
            var status = ca().AudioObjectSetPropertyData(SYSTEM_OBJECT, address, 0, null, 4, data);
            if (status != 0) {
                log.warn("Unable to set default {} device to {} ({})", output ? "output" : "input", deviceId, status);
            }
        }
    }

    @Nullable
    public Float getVolume(int deviceId, int scope) {
        var master = getFloat(deviceId, PROP_VOLUME_SCALAR, scope, ELEMENT_MAIN);
        if (master != null) {
            return master;
        }
        var sum = 0f;
        var count = 0;
        for (var element : channelElements(deviceId, scope)) {
            var volume = getFloat(deviceId, PROP_VOLUME_SCALAR, scope, element);
            if (volume != null) {
                sum += volume;
                count++;
            }
        }
        return count == 0 ? null : sum / count;
    }

    public void setVolume(int deviceId, int scope, float volume) {
        var clamped = Math.clamp(volume, 0, 1);
        var anySet = setFloat(deviceId, PROP_VOLUME_SCALAR, scope, ELEMENT_MAIN, clamped);
        if (!anySet) {
            for (var element : channelElements(deviceId, scope)) {
                anySet |= setFloat(deviceId, PROP_VOLUME_SCALAR, scope, element, clamped);
            }
        }
        if (!anySet) {
            warnMissingControl(PROP_VOLUME_SCALAR, deviceId, scope, "Device {} has no settable volume on scope {}");
        }
    }

    @Nullable
    public Boolean getMute(int deviceId, int scope) {
        var master = getInt(deviceId, PROP_MUTE, scope, ELEMENT_MAIN);
        if (master != null) {
            return master != 0;
        }
        for (var element : channelElements(deviceId, scope)) {
            var muted = getInt(deviceId, PROP_MUTE, scope, element);
            if (muted != null) {
                return muted != 0;
            }
        }
        return null;
    }

    public void setMute(int deviceId, int scope, boolean mute) {
        var anySet = setInt(deviceId, PROP_MUTE, scope, ELEMENT_MAIN, mute ? 1 : 0);
        if (!anySet) {
            for (var element : channelElements(deviceId, scope)) {
                anySet |= setInt(deviceId, PROP_MUTE, scope, element, mute ? 1 : 0);
            }
        }
        if (!anySet) {
            warnMissingControl(PROP_MUTE, deviceId, scope, "Device {} has no mute control on scope {}");
        }
    }

    /**
     * Channels to use when the main element (0, the master control) is missing or not settable, e.g. DisplayPort
     * monitors that only expose per-channel volume. Prefers the device's preferred stereo pair, falls back to 1/2.
     */
    private int[] channelElements(int deviceId, int scope) {
        if (hasProperty(deviceId, PROP_PREFERRED_STEREO_CHANNELS, scope, ELEMENT_MAIN)) {
            try (var data = new Memory(8)) {
                var size = new IntByReference(8);
                var status = ca().AudioObjectGetPropertyData(deviceId, address(PROP_PREFERRED_STEREO_CHANNELS, scope, ELEMENT_MAIN), 0, null, size, data);
                if (status == 0 && size.getValue() == 8) {
                    return new int[] { data.getInt(0), data.getInt(4) };
                }
            }
        }
        return FALLBACK_CHANNELS;
    }

    private void warnMissingControl(int selector, int deviceId, int scope, String message) {
        if (warnedMissingControls.add(selector + "/" + deviceId + "/" + scope)) {
            log.warn(message, deviceId, scope);
        } else {
            log.trace(message, deviceId, scope);
        }
    }

    public ListenerHandle addListener(int objectId, int selector, int scope, Runnable callback) {
        var address = address(selector, scope, ELEMENT_WILDCARD);
        CoreAudioLib.AudioObjectPropertyListenerProc proc = (objId, numberAddresses, addresses, clientData) -> {
            try {
                callback.run();
            } catch (RuntimeException e) {
                log.error("CoreAudio listener failed", e);
            }
            return 0;
        };
        var status = ca().AudioObjectAddPropertyListener(objectId, address, proc, null);
        if (status != 0) {
            log.warn("Unable to add CoreAudio listener for {} on {} ({})", selector, objectId, status);
            return null;
        }
        return new ListenerHandle(objectId, address, proc);
    }

    public void removeListener(@Nullable ListenerHandle handle) {
        if (handle == null) {
            return;
        }
        ca().AudioObjectRemovePropertyListener(handle.objectId(), handle.address(), handle.proc(), null);
    }

    private boolean hasProperty(int objectId, int selector, int scope, int element) {
        return ca().AudioObjectHasProperty(objectId, address(selector, scope, element)) != 0;
    }

    private boolean isSettable(int objectId, int selector, int scope, int element) {
        var settable = new ByteByReference();
        var status = ca().AudioObjectIsPropertySettable(objectId, address(selector, scope, element), settable);
        return status == 0 && settable.getValue() != 0;
    }

    private int streamCount(int deviceId, int scope) {
        var size = new IntByReference();
        var status = ca().AudioObjectGetPropertyDataSize(deviceId, address(PROP_STREAMS, scope, ELEMENT_MAIN), 0, null, size);
        return status == 0 ? size.getValue() / 4 : 0;
    }

    @Nullable
    private String getString(int objectId, int selector) {
        if (!hasProperty(objectId, selector, SCOPE_GLOBAL, ELEMENT_MAIN)) {
            return null;
        }
        try (var data = new Memory(Native.POINTER_SIZE)) {
            var size = new IntByReference(Native.POINTER_SIZE);
            var status = ca().AudioObjectGetPropertyData(objectId, address(selector, SCOPE_GLOBAL, ELEMENT_MAIN), 0, null, size, data);
            if (status != 0) {
                return null;
            }
            var stringPointer = data.getPointer(0);
            if (stringPointer == null) {
                return null;
            }
            var cfString = new CoreFoundation.CFStringRef(stringPointer);
            try {
                return cfString.stringValue();
            } finally {
                CoreFoundation.INSTANCE.CFRelease(cfString);
            }
        }
    }

    @Nullable
    private Float getFloat(int objectId, int selector, int scope, int element) {
        if (!hasProperty(objectId, selector, scope, element)) {
            return null;
        }
        try (var data = new Memory(4)) {
            var size = new IntByReference(4);
            var status = ca().AudioObjectGetPropertyData(objectId, address(selector, scope, element), 0, null, size, data);
            return status == 0 ? data.getFloat(0) : null;
        }
    }

    private boolean setFloat(int objectId, int selector, int scope, int element, float value) {
        if (!hasProperty(objectId, selector, scope, element) || !isSettable(objectId, selector, scope, element)) {
            return false;
        }
        try (var data = new Memory(4)) {
            data.setFloat(0, value);
            return ca().AudioObjectSetPropertyData(objectId, address(selector, scope, element), 0, null, 4, data) == 0;
        }
    }

    @Nullable
    private Integer getInt(int objectId, int selector, int scope, int element) {
        if (!hasProperty(objectId, selector, scope, element)) {
            return null;
        }
        try (var data = new Memory(4)) {
            var size = new IntByReference(4);
            var status = ca().AudioObjectGetPropertyData(objectId, address(selector, scope, element), 0, null, size, data);
            return status == 0 ? data.getInt(0) : null;
        }
    }

    private boolean setInt(int objectId, int selector, int scope, int element, int value) {
        if (!hasProperty(objectId, selector, scope, element) || !isSettable(objectId, selector, scope, element)) {
            return false;
        }
        try (var data = new Memory(4)) {
            data.setInt(0, value);
            return ca().AudioObjectSetPropertyData(objectId, address(selector, scope, element), 0, null, 4, data) == 0;
        }
    }

    private static CoreAudioLib.AudioObjectPropertyAddress address(int selector, int scope, int element) {
        return new CoreAudioLib.AudioObjectPropertyAddress(selector, scope, element);
    }

    static int fourcc(String code) {
        var bytes = code.getBytes(StandardCharsets.US_ASCII);
        return (bytes[0] & 0xFF) << 24 | (bytes[1] & 0xFF) << 16 | (bytes[2] & 0xFF) << 8 | bytes[3] & 0xFF;
    }
}
