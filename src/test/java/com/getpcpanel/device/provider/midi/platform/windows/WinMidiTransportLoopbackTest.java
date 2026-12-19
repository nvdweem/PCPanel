package com.getpcpanel.device.provider.midi.platform.windows;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;

import com.getpcpanel.device.provider.midi.MidiTransport.MidiListener;
import com.getpcpanel.device.provider.midi.MidiTransport.MidiMessage;
import com.sun.jna.Pointer;
import com.sun.jna.ptr.IntByReference;

/**
 * Round-trips messages between {@link WinMidiTransport} and a virtual MIDI device the test creates through the
 * teVirtualMIDI driver. Run with {@code -Dpcpanel.miditest=true} on a Windows machine that has loopMIDI installed.
 */
@EnabledOnOs(OS.WINDOWS)
@EnabledIfSystemProperty(named = "pcpanel.miditest", matches = "true")
class WinMidiTransportLoopbackTest {
    private static final String DEVICE = "PCPanel test device";
    private static TeVirtualMidi te;
    private static Pointer port;
    private final WinMidiTransport transport = new WinMidiTransport();

    @BeforeAll
    static void createDevice() {
        te = TeVirtualMidi.load();
        port = te.virtualMIDICreatePortEx2(Native0.wide(DEVICE), null, null, 65535,
                TeVirtualMidi.TE_VM_FLAGS_PARSE_RX | TeVirtualMidi.TE_VM_FLAGS_INSTANTIATE_BOTH);
        assertNotNull(port, "teVirtualMIDI refused to create a port");
        // Windows announces the new device asynchronously.
        var transport = new WinMidiTransport();
        var deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (transport.listPorts().stream().noneMatch(p -> p.name().equals(DEVICE)) && System.nanoTime() < deadline) {
            sleep(50);
        }
    }

    /** Windows MIDI Services connects an opened input to its device a moment later; input sent before then is lost. */
    private static void awaitInputConnected() {
        sleep(500);
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    @AfterAll
    static void closeDevice() {
        if (port != null) {
            te.virtualMIDIClosePort(port);
        }
    }

    private String deviceId() {
        return transport.listPorts().stream().filter(p -> p.name().equals(DEVICE)).findFirst().orElseThrow().id();
    }

    @Test
    void listsLoopbackAsInputAndOutput() {
        var info = transport.listPorts().stream().filter(p -> p.name().equals(DEVICE)).findFirst().orElseThrow();

        assertTrue(info.input());
        assertTrue(info.output());
    }

    @Test
    void shortMessageReachesListener() throws Exception {
        var received = new LinkedBlockingQueue<MidiMessage>();
        try (var connection = transport.open(deviceId(), received::add)) {
            awaitInputConnected();
            te.virtualMIDISendData(port, new byte[] { (byte) 0xB0, 0x07, 0x64 }, 3);

            assertEquals(new MidiMessage(0xB0, 7, 100), received.poll(2, TimeUnit.SECONDS));
        }
    }

    @Test
    void sysexReachesListener() throws Exception {
        var received = new LinkedBlockingQueue<byte[]>();
        var sysex = sysex(300);
        try (var connection = transport.open(deviceId(), new MidiListener() {
            @Override
            public void onShort(MidiMessage message) {
            }

            @Override
            public void onSysex(byte[] data) {
                received.add(data);
            }
        })) {
            awaitInputConnected();
            te.virtualMIDISendData(port, sysex, sysex.length);

            assertArrayEquals(sysex, received.poll(2, TimeUnit.SECONDS));
        }
    }

    @Test
    void sysexLongerThanOneBufferReachesListenerRepeatedly() throws Exception {
        var received = new LinkedBlockingQueue<byte[]>();
        var sysex = sysex(10_000);
        try (var connection = transport.open(deviceId(), new MidiListener() {
            @Override
            public void onShort(MidiMessage message) {
            }

            @Override
            public void onSysex(byte[] data) {
                received.add(data);
            }
        })) {
            awaitInputConnected();
            // Five messages of three buffers each: buffers have to go back to the driver to receive them all.
            for (var i = 0; i < 5; i++) {
                te.virtualMIDISendData(port, sysex, sysex.length);
                assertArrayEquals(sysex, received.poll(2, TimeUnit.SECONDS), "message " + i);
            }
        }
    }

    @Test
    void sentShortAndSysexReachDevice() {
        var sysex = sysex(300);
        try (var connection = transport.open(deviceId(), m -> { })) {
            assertTrue(connection.canSend());
            connection.send(new MidiMessage(0x90, 60, 127));
            connection.sendSysex(sysex);

            assertArrayEquals(new byte[] { (byte) 0x90, 60, 127 }, readFromDevice());
            assertArrayEquals(sysex, readFromDevice());
        }
    }

    @Test
    void closeIsIdempotentAndStopsReaderThread() throws Exception {
        var connection = transport.open(deviceId(), m -> { });
        connection.close();
        connection.close();

        assertFalse(connection.isOpen());
        var deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(1);
        while (readerThreadAlive() && System.nanoTime() < deadline) {
            Thread.sleep(20);
        }
        assertFalse(readerThreadAlive());
    }

    private static boolean readerThreadAlive() {
        return Thread.getAllStackTraces().keySet().stream().anyMatch(t -> t.getName().equals("pcpanel-midi-in-" + DEVICE) && t.isAlive());
    }

    private static byte[] readFromDevice() {
        var buffer = new byte[65535];
        var length = new IntByReference(buffer.length);
        assertTrue(te.virtualMIDIGetData(port, buffer, length));
        return Arrays.copyOf(buffer, length.getValue());
    }

    private static byte[] sysex(int length) {
        var data = new byte[length];
        data[0] = (byte) 0xF0;
        for (var i = 1; i < length - 1; i++) {
            data[i] = (byte) (i & 0x7F);
        }
        data[length - 1] = (byte) 0xF7;
        return data;
    }

    private static final class Native0 {
        static char[] wide(String s) {
            return (s + '\0').toCharArray();
        }
    }
}
