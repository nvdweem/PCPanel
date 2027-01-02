package com.getpcpanel.integration.volume.platform.osx;

import static com.getpcpanel.integration.volume.platform.osx.ProcessTap.logOnError;
import static com.getpcpanel.integration.volume.platform.osx.ProcessTap.throwOnError;

import java.util.UUID;

import javax.annotation.Nullable;

import com.getpcpanel.platform.MacBuild;
import com.sun.jna.Memory;
import com.sun.jna.Pointer;
import com.sun.jna.ptr.IntByReference;
import com.sun.jna.ptr.PointerByReference;

import jakarta.enterprise.context.ApplicationScoped;
import lombok.RequiredArgsConstructor;
import lombok.extern.log4j.Log4j2;

/**
 * Records apps and outputs through a CoreAudio tap (macOS 14.4+) that leaves what it records audible, wrapped in a private
 * aggregate device holding nothing else, and inputs directly. Without the "System Audio Recording" consent a tap brings
 * silence; an input asks for the microphone consent.
 */
@Log4j2
@MacBuild
@ApplicationScoped
@RequiredArgsConstructor
class CoreAudioRecorder implements OsxRecorder {
    private static final int PROP_TAP_FORMAT = CoreAudioWrapper.fourcc("tfmt");
    /** An AudioStreamBasicDescription, which starts with the sample rate as a double. */
    private static final int FORMAT_SIZE = 40;

    private final CoreAudioWrapper wrapper;

    @Override
    public Recording start(Source source, Samples samples) {
        return switch (source) {
            case Source.Input(var deviceId) -> new Io(0, deviceId, samples);
            case Source.Processes(var objects) -> tap(samples, () -> ObjcFoundation.msg(ObjcFoundation.msg(ObjcFoundation.cls("CATapDescription"), "alloc"),
                    "initStereoMixdownOfProcesses:", ObjcFoundation.nsNumbers(objects)));
            case Source.Output(var uid, var except) -> tap(samples, () -> ObjcFoundation.msg(ObjcFoundation.msg(ObjcFoundation.cls("CATapDescription"), "alloc"),
                    "initExcludingProcesses:andDeviceUID:withStream:", ObjcFoundation.nsNumbers(except), ObjcFoundation.nsString(uid), 0));
        };
    }

    private interface Description {
        Pointer create();
    }

    private Recording tap(Samples samples, Description descriptions) {
        var lib = CoreAudioTapLib.INSTANCE;
        var tapId = 0;
        var aggregateId = 0;
        var pool = ObjcFoundation.autoreleasePoolPush();
        try {
            var description = descriptions.create();
            try {
                ObjcFoundation.msg(description, "setName:", ObjcFoundation.nsString("PCPanel level"));
                ObjcFoundation.msg(description, "setPrivate:", 1);
                var tapIdRef = new IntByReference();
                throwOnError(lib.AudioHardwareCreateProcessTap(description, tapIdRef), "AudioHardwareCreateProcessTap");
                tapId = tapIdRef.getValue();
                var uuid = ObjcFoundation.javaString(ObjcFoundation.msg(ObjcFoundation.msg(description, "UUID"), "UUIDString"));
                var aggregateIdRef = new IntByReference();
                throwOnError(lib.AudioHardwareCreateAggregateDevice(aggregate(uuid), aggregateIdRef), "AudioHardwareCreateAggregateDevice");
                aggregateId = aggregateIdRef.getValue();
            } finally {
                ObjcFoundation.release(description);
            }
            return new Io(tapId, aggregateId, samples);
        } catch (RuntimeException e) {
            if (aggregateId != 0) {
                lib.AudioHardwareDestroyAggregateDevice(aggregateId);
            }
            if (tapId != 0) {
                lib.AudioHardwareDestroyProcessTap(tapId);
            }
            throw e;
        } finally {
            ObjcFoundation.autoreleasePoolPop(pool);
        }
    }

    private static Pointer aggregate(String tapUuid) {
        var tap = ObjcFoundation.nsMutableDictionary();
        ObjcFoundation.put(tap, "uid", ObjcFoundation.nsString(tapUuid));
        var result = ObjcFoundation.nsMutableDictionary();
        ObjcFoundation.put(result, "name", ObjcFoundation.nsString("PCPanel level"));
        ObjcFoundation.put(result, "uid", ObjcFoundation.nsString("com.getpcpanel.level." + UUID.randomUUID()));
        ObjcFoundation.put(result, "private", ObjcFoundation.nsBool(true));
        ObjcFoundation.put(result, "stacked", ObjcFoundation.nsBool(false));
        ObjcFoundation.put(result, "taps", ObjcFoundation.nsArray(tap));
        ObjcFoundation.put(result, "tapautostart", ObjcFoundation.nsBool(true));
        return result;
    }

    private static double tapRate(int tapId) {
        try (var data = new Memory(FORMAT_SIZE)) {
            var size = new IntByReference(FORMAT_SIZE);
            var status = CoreAudioLib.INSTANCE.AudioObjectGetPropertyData(tapId,
                    new CoreAudioLib.AudioObjectPropertyAddress(PROP_TAP_FORMAT, CoreAudioWrapper.SCOPE_GLOBAL, 0), 0, null, size, data);
            return status == 0 ? data.getDouble(0) : 0;
        }
    }

    /** The running IO of an input, or of a tap's aggregate device, which goes with it. */
    private final class Io implements Recording {
        private final int tapId;
        private final int deviceId;
        private final double rate;
        private final Pointer ioProcId;
        // A strong reference: JNA only weakly tracks callbacks, but CoreAudio keeps the function pointer.
        @SuppressWarnings({ "FieldCanBeLocal", "unused" }) private final CoreAudioTapLib.AudioDeviceIOProc proc;
        private float[] buffer = new float[0];
        private boolean closed;

        Io(int tapId, int deviceId, Samples samples) {
            this.tapId = tapId;
            this.deviceId = deviceId;
            rate = rate();
            if (rate <= 0) {
                throw new ProcessTap.TapCreationException("Reading the sample rate", 0);
            }
            var lib = CoreAudioTapLib.INSTANCE;
            var procIdRef = new PointerByReference();
            proc = (device, now, input, inputTime, output, outputTime, clientData) -> take(input, output, samples);
            throwOnError(lib.AudioDeviceCreateIOProcID(deviceId, proc, null, procIdRef), "AudioDeviceCreateIOProcID");
            ioProcId = procIdRef.getValue();
            var status = lib.AudioDeviceStart(deviceId, ioProcId);
            if (status != 0) {
                lib.AudioDeviceDestroyIOProcID(deviceId, ioProcId);
                throw new ProcessTap.TapCreationException("AudioDeviceStart", status);
            }
        }

        private double rate() {
            return tapId == 0 ? wrapper.liveSampleRate(deviceId) : tapRate(tapId);
        }

        /** Hands over the first stream; a device that also plays gets silence from us. */
        private int take(@Nullable Pointer input, @Nullable Pointer output, Samples samples) {
            if (output != null) {
                for (var i = 0; i < output.getInt(0); i++) {
                    var offset = ProcessTap.ABL_BUFFERS_OFFSET + (long) i * ProcessTap.ABL_BUFFER_SIZE;
                    var data = output.getPointer(offset + 8);
                    if (data != null) {
                        data.setMemory(0, output.getInt(offset + 4), (byte) 0);
                    }
                }
            }
            if (input == null || input.getInt(0) == 0) {
                return 0;
            }
            var channels = input.getInt(ProcessTap.ABL_BUFFERS_OFFSET);
            var floats = input.getInt(ProcessTap.ABL_BUFFERS_OFFSET + 4L) / Float.BYTES;
            var data = input.getPointer(ProcessTap.ABL_BUFFERS_OFFSET + 8L);
            if (data == null || channels <= 0) {
                return 0;
            }
            if (buffer.length < floats) {
                buffer = new float[floats];
            }
            data.read(0, buffer, 0, floats);
            samples.accept(buffer, floats / channels, channels);
            return 0;
        }

        @Override
        public int sampleRate() {
            return (int) Math.round(rate);
        }

        @Override
        public synchronized boolean alive() {
            return !closed && rate() == rate;
        }

        @Override
        public synchronized void close() {
            if (closed) {
                return;
            }
            closed = true;
            var lib = CoreAudioTapLib.INSTANCE;
            logOnError(lib.AudioDeviceStop(deviceId, ioProcId), "AudioDeviceStop");
            logOnError(lib.AudioDeviceDestroyIOProcID(deviceId, ioProcId), "AudioDeviceDestroyIOProcID");
            if (tapId != 0) {
                logOnError(lib.AudioHardwareDestroyAggregateDevice(deviceId), "AudioHardwareDestroyAggregateDevice");
                logOnError(lib.AudioHardwareDestroyProcessTap(tapId), "AudioHardwareDestroyProcessTap");
            }
        }
    }
}
