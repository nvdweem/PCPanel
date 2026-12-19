package com.getpcpanel.device.provider.midi.platform.windows;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import javax.annotation.Nullable;

import com.getpcpanel.device.provider.midi.MidiByteParser;
import com.getpcpanel.device.provider.midi.MidiPortPairing;
import com.getpcpanel.device.provider.midi.MidiPortPairing.Paired;
import com.getpcpanel.device.provider.midi.MidiPortPairing.RawPort;
import com.getpcpanel.device.provider.midi.MidiTransport;
import com.getpcpanel.device.provider.midi.platform.windows.WinMM.MIDIHDR;
import com.getpcpanel.device.provider.midi.platform.windows.WinMM.MIDIINCAPS;
import com.getpcpanel.device.provider.midi.platform.windows.WinMM.MIDIOUTCAPS;
import com.getpcpanel.platform.WindowsBuild;
import com.sun.jna.Memory;
import com.sun.jna.Pointer;
import com.sun.jna.platform.win32.BaseTSD.DWORD_PTR;
import com.sun.jna.platform.win32.Kernel32;
import com.sun.jna.platform.win32.User32;
import com.sun.jna.platform.win32.WinDef.LPARAM;
import com.sun.jna.platform.win32.WinDef.WPARAM;
import com.sun.jna.platform.win32.WinUser;
import com.sun.jna.platform.win32.WinUser.MSG;
import com.sun.jna.ptr.PointerByReference;

import jakarta.enterprise.context.ApplicationScoped;
import lombok.extern.log4j.Log4j2;

/**
 * The Windows {@link MidiTransport}, over WinMM. A device's input and output are separate WinMM devices, paired by
 * name ({@link MidiPortPairing}); WinMM's device numbers change as devices come and go, so {@link #open} looks the id
 * up again.
 *
 * <p>Each open input has a thread of its own that opens the device with {@code CALLBACK_THREAD} and runs a message
 * loop: WinMM posts short messages and filled SysEx buffers to it, and it closes the device itself, so nothing touches
 * the device from two threads. WinMM opens a device for one program at a time; a device another program holds fails to
 * open.
 */
@Log4j2
@WindowsBuild
@ApplicationScoped
public class WinMidiTransport implements MidiTransport {
    private static final int SYSEX_BUFFERS = 4;
    private static final int SYSEX_BUFFER_SIZE = 4096;
    private static final int WM_CLOSE_INPUT = WinUser.WM_USER + 1;
    private static final long SYSEX_SEND_TIMEOUT_MS = 1000;

    private volatile boolean unavailableLogged;

    @Override
    public List<MidiPortInfo> listPorts() {
        try {
            return MidiPortPairing.pair(inputs(), outputs()).stream()
                                  .map(p -> new MidiPortInfo(p.id(), p.name(), p.in() != null, p.out() != null))
                                  .toList();
        } catch (Throwable t) {
            if (!unavailableLogged) {
                unavailableLogged = true;
                log.warn("MIDI unavailable (cannot list WinMM devices): {}", t.toString());
            }
            return List.of();
        }
    }

    private static List<RawPort> inputs() {
        var mm = WinMM.INSTANCE;
        var result = new ArrayList<RawPort>();
        for (var i = 0; i < mm.midiInGetNumDevs(); i++) {
            var caps = new MIDIINCAPS();
            if (mm.midiInGetDevCapsW(new DWORD_PTR(i), caps, caps.size()) == WinMM.MMSYSERR_NOERROR) {
                result.add(new RawPort(caps.name(), i));
            }
        }
        return result;
    }

    private static List<RawPort> outputs() {
        var mm = WinMM.INSTANCE;
        var result = new ArrayList<RawPort>();
        for (var i = 0; i < mm.midiOutGetNumDevs(); i++) {
            var caps = new MIDIOUTCAPS();
            if (mm.midiOutGetDevCapsW(new DWORD_PTR(i), caps, caps.size()) == WinMM.MMSYSERR_NOERROR) {
                result.add(new RawPort(caps.name(), i));
            }
        }
        return result;
    }

    @Override
    public MidiConnection open(String id, MidiListener listener) {
        Paired port;
        try {
            port = MidiPortPairing.pair(inputs(), outputs()).stream().filter(p -> p.id().equals(id)).findFirst().orElse(null);
        } catch (Throwable t) {
            throw new IllegalStateException("MIDI unavailable: " + t, t);
        }
        if (port == null) {
            throw new IllegalStateException("No MIDI device " + id);
        }
        Output output = null;
        Input input = null;
        try {
            if (port.out() != null) {
                output = Output.open((Integer) port.out().handle());
            }
            if (port.in() != null) {
                input = Input.open(port.name(), (Integer) port.in().handle(), listener);
            }
        } catch (RuntimeException e) {
            if (output != null) {
                output.close();
            }
            throw e;
        }
        return new WinConnection(id, input, output);
    }

    static String describe(int result) {
        return result == WinMM.MMSYSERR_ALLOCATED ? "in use by another program" : "WinMM error " + result;
    }

    private static final class WinConnection implements MidiConnection {
        private final String id;
        @Nullable private final Input input;
        @Nullable private final Output output;
        private volatile boolean open = true;

        private WinConnection(String id, @Nullable Input input, @Nullable Output output) {
            this.id = id;
            this.input = input;
            this.output = output;
        }

        @Override
        public String deviceId() {
            return id;
        }

        @Override
        public boolean isOpen() {
            return open;
        }

        @Override
        public boolean canSend() {
            return output != null;
        }

        @Override
        public void send(MidiMessage message) {
            if (open && output != null) {
                output.send(message);
            }
        }

        @Override
        public void sendSysex(byte[] data) {
            if (open && output != null) {
                output.sendSysex(data);
            }
        }

        @Override
        public synchronized void close() {
            if (!open) {
                return;
            }
            open = false;
            if (input != null) {
                input.close();
            }
            if (output != null) {
                output.close();
            }
        }
    }

    /** An open WinMM input and the thread whose message queue it posts to. */
    private static final class Input {
        private final Thread thread;
        private final CompletableFuture<Integer> threadId = new CompletableFuture<>();
        private final CompletableFuture<Void> opened = new CompletableFuture<>();
        private final int deviceIndex;
        private final MidiByteParser shortParser;
        private final MidiByteParser sysexParser;
        private final MidiListener listener;
        private final List<MIDIHDR> headers = new ArrayList<>();
        private Pointer handle;

        private Input(String name, int deviceIndex, MidiListener listener) {
            this.deviceIndex = deviceIndex;
            this.listener = listener;
            shortParser = new MidiByteParser(listener);
            sysexParser = new MidiByteParser(listener);
            thread = new Thread(this::run, "pcpanel-midi-in-" + name);
            thread.setDaemon(true);
        }

        static Input open(String name, int deviceIndex, MidiListener listener) {
            var input = new Input(name, deviceIndex, listener);
            input.thread.start();
            try {
                input.opened.get(5, TimeUnit.SECONDS);
            } catch (Exception e) {
                input.close();
                var cause = e.getCause() != null ? e.getCause() : e;
                throw cause instanceof IllegalStateException ise ? ise : new IllegalStateException("Unable to open MIDI input: " + cause, cause);
            }
            return input;
        }

        private void run() {
            var user32 = User32.INSTANCE;
            var msg = new MSG();
            // Creates this thread's message queue before WinMM posts to it.
            user32.PeekMessage(msg, null, WinUser.WM_USER, WinUser.WM_USER, 0);
            threadId.complete(Kernel32.INSTANCE.GetCurrentThreadId());
            if (!openDevice()) {
                return;
            }
            try {
                while (user32.GetMessage(msg, null, 0, 0) > 0) {
                    if (msg.message == WM_CLOSE_INPUT) {
                        break;
                    }
                    dispatch(msg);
                }
            } catch (Throwable t) {
                log.error("MIDI input loop failed", t);
                listener.onError(t);
            } finally {
                closeDevice();
            }
        }

        private boolean openDevice() {
            var mm = WinMM.INSTANCE;
            var ref = new PointerByReference();
            var result = mm.midiInOpen(ref, deviceIndex, new DWORD_PTR(Kernel32.INSTANCE.GetCurrentThreadId()), new DWORD_PTR(0), WinMM.CALLBACK_THREAD);
            if (result != WinMM.MMSYSERR_NOERROR) {
                opened.completeExceptionally(new IllegalStateException(describe(result)));
                return false;
            }
            handle = ref.getValue();
            for (var i = 0; i < SYSEX_BUFFERS; i++) {
                var header = new MIDIHDR();
                header.lpData = new Memory(SYSEX_BUFFER_SIZE);
                header.dwBufferLength = SYSEX_BUFFER_SIZE;
                header.write();
                mm.midiInPrepareHeader(handle, header, header.size());
                mm.midiInAddBuffer(handle, header, header.size());
                headers.add(header);
            }
            result = mm.midiInStart(handle);
            if (result != WinMM.MMSYSERR_NOERROR) {
                closeDevice();
                opened.completeExceptionally(new IllegalStateException(describe(result)));
                return false;
            }
            opened.complete(null);
            return true;
        }

        private void dispatch(MSG msg) {
            var param = msg.lParam.longValue();
            if (msg.message == WinMM.MM_MIM_DATA) {
                var packed = (int) param;
                var bytes = MidiByteParser.encode(new MidiMessage(packed & 0xFF, (packed >> 8) & 0x7F, (packed >> 16) & 0x7F));
                shortParser.feed(bytes, 0, bytes.length);
            } else if (msg.message == WinMM.MM_MIM_LONGDATA || msg.message == WinMM.MM_MIM_LONGERROR) {
                // Every returned buffer goes back to the driver, empty or errored ones too, or SysEx input runs dry.
                for (var header : headers) {
                    if (Pointer.nativeValue(header.getPointer()) == param) {
                        header.read();
                        if (msg.message == WinMM.MM_MIM_LONGDATA && header.dwBytesRecorded > 0) {
                            sysexParser.feed(header.lpData.getByteArray(0, header.dwBytesRecorded), 0, header.dwBytesRecorded);
                        }
                        header.dwBytesRecorded = 0;
                        WinMM.INSTANCE.midiInAddBuffer(handle, header, header.size());
                        return;
                    }
                }
            }
        }

        private void closeDevice() {
            if (handle == null) {
                return;
            }
            var mm = WinMM.INSTANCE;
            mm.midiInStop(handle);
            mm.midiInReset(handle);
            for (var header : headers) {
                // The reset marked the buffers done in native memory; read that back before JNA writes the header.
                header.read();
                mm.midiInUnprepareHeader(handle, header, header.size());
            }
            var result = mm.midiInClose(handle);
            if (result != WinMM.MMSYSERR_NOERROR) {
                log.warn("Closing a MIDI input failed: {}", describe(result));
            }
            handle = null;
        }

        void close() {
            if (!thread.isAlive()) {
                return;
            }
            try {
                int id = threadId.get(1, TimeUnit.SECONDS);
                User32.INSTANCE.PostThreadMessage(id, WM_CLOSE_INPUT, new WPARAM(0), new LPARAM(0));
                thread.join(1000);
            } catch (Exception e) {
                log.debug("Closing MIDI input: {}", e.toString());
            }
        }
    }

    /** An open WinMM output; sends are serialized. */
    private static final class Output {
        private final Pointer handle;

        private Output(Pointer handle) {
            this.handle = handle;
        }

        static Output open(int deviceIndex) {
            var ref = new PointerByReference();
            var result = WinMM.INSTANCE.midiOutOpen(ref, deviceIndex, new DWORD_PTR(0), new DWORD_PTR(0), WinMM.CALLBACK_NULL);
            if (result != WinMM.MMSYSERR_NOERROR) {
                throw new IllegalStateException(describe(result));
            }
            return new Output(ref.getValue());
        }

        synchronized void send(MidiMessage message) {
            var bytes = MidiByteParser.encode(message);
            var packed = 0;
            for (var i = 0; i < bytes.length; i++) {
                packed |= (bytes[i] & 0xFF) << (8 * i);
            }
            var result = WinMM.INSTANCE.midiOutShortMsg(handle, packed);
            if (result != WinMM.MMSYSERR_NOERROR) {
                log.debug("MIDI send failed: {}", describe(result));
            }
        }

        synchronized void sendSysex(byte[] data) {
            var mm = WinMM.INSTANCE;
            var buffer = new Memory(data.length);
            buffer.write(0, data, 0, data.length);
            var header = new MIDIHDR();
            header.lpData = buffer;
            header.dwBufferLength = data.length;
            header.write();
            if (mm.midiOutPrepareHeader(handle, header, header.size()) != WinMM.MMSYSERR_NOERROR) {
                return;
            }
            var result = mm.midiOutLongMsg(handle, header, header.size());
            if (result == WinMM.MMSYSERR_NOERROR && !awaitDone(header)) {
                // Still sending: stop it, so the driver lets go of the buffer before it is freed.
                log.debug("MIDI SysEx send of {} bytes timed out", data.length);
                mm.midiOutReset(handle);
                awaitDone(header);
            } else if (result != WinMM.MMSYSERR_NOERROR) {
                log.debug("MIDI SysEx send failed: {}", describe(result));
            }
            header.read();
            mm.midiOutUnprepareHeader(handle, header, header.size());
        }

        private static boolean awaitDone(MIDIHDR header) {
            var deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(SYSEX_SEND_TIMEOUT_MS);
            while (((Integer) header.readField("dwFlags") & WinMM.MHDR_DONE) == 0) {
                if (System.nanoTime() >= deadline) {
                    return false;
                }
                sleepBriefly();
            }
            return true;
        }

        private static void sleepBriefly() {
            try {
                Thread.sleep(1);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }

        synchronized void close() {
            WinMM.INSTANCE.midiOutReset(handle);
            WinMM.INSTANCE.midiOutClose(handle);
        }
    }
}
