package com.getpcpanel.device.provider.midi.platform.osx;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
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
import com.sun.jna.Platform;
import com.sun.jna.platform.mac.CoreFoundation.CFStringRef;
import com.sun.jna.ptr.IntByReference;

/**
 * Round-trips messages between {@link OsxMidiTransport} and a virtual source and destination the test creates to stand
 * in for a controller. Run on macOS with {@code -Dpcpanel.mactest=true} (the manual macOS native tests workflow).
 */
@EnabledOnOs(OS.MAC)
@EnabledIfSystemProperty(named = "pcpanel.mactest", matches = "true")
class OsxMidiTransportMacTest {
    private static final String DEVICE = "PCPanel test device";
    private static final CoreMidi MIDI = CoreMidi.INSTANCE;
    private static final LinkedBlockingQueue<byte[]> deviceReceived = new LinkedBlockingQueue<>();
    // Held so the callback is not collected while CoreMIDI can call it.
    private static final CoreMidi.MIDIReadProc DEVICE_READ = (list, refCon, connRefCon) ->
            MidiPacketList.forEachPacket(list, deviceReceived::add, Platform.isARM());
    private static int client;
    private static int source;
    private static int destination;
    private final OsxMidiTransport transport = new OsxMidiTransport();

    @BeforeAll
    static void createDevice() throws Exception {
        var ref = new IntByReference();
        assertEquals(0, MIDI.MIDIClientCreate(CFStringRef.createCFString("PCPanel test"), null, null, ref));
        client = ref.getValue();
        assertEquals(0, MIDI.MIDISourceCreate(client, CFStringRef.createCFString(DEVICE), ref));
        source = ref.getValue();
        assertEquals(0, MIDI.MIDIDestinationCreate(client, CFStringRef.createCFString(DEVICE), DEVICE_READ, null, ref));
        destination = ref.getValue();
        Thread.sleep(200);
    }

    @AfterAll
    static void closeDevice() {
        MIDI.MIDIEndpointDispose(source);
        MIDI.MIDIEndpointDispose(destination);
        MIDI.MIDIClientDispose(client);
    }

    private String deviceId() {
        return transport.listPorts().stream().filter(p -> p.name().equals(DEVICE)).findFirst().orElseThrow().id();
    }

    private static void sendFromDevice(byte[] data) {
        assertEquals(0, MIDI.MIDIReceived(source, MidiPacketList.of(data, 0, data.length)));
    }

    @Test
    void listsVirtualDevice() {
        var info = transport.listPorts().stream().filter(p -> p.name().equals(DEVICE)).findFirst().orElseThrow();

        assertTrue(info.input());
        assertTrue(info.output());
    }

    @Test
    void receivesShortFromVirtualSource() throws Exception {
        var received = new LinkedBlockingQueue<MidiMessage>();
        try (var connection = transport.open(deviceId(), received::add)) {
            sendFromDevice(new byte[] { (byte) 0xB0, 0x07, 0x64 });

            assertEquals(new MidiMessage(0xB0, 7, 100), received.poll(2, TimeUnit.SECONDS));
        }
    }

    @Test
    void receivesSysex() throws Exception {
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
            sendFromDevice(sysex);

            assertArrayEquals(sysex, received.poll(2, TimeUnit.SECONDS));
        }
    }

    @Test
    void sendsToVirtualDestination() throws Exception {
        deviceReceived.clear();
        var sysex = sysex(300);
        try (var connection = transport.open(deviceId(), m -> { })) {
            connection.send(new MidiMessage(0x90, 60, 127));
            connection.sendSysex(sysex);

            assertArrayEquals(new byte[] { (byte) 0x90, 60, 127 }, deviceReceived.poll(2, TimeUnit.SECONDS));
            var out = new ByteArrayOutputStream();
            while (out.size() < sysex.length) {
                var chunk = deviceReceived.poll(2, TimeUnit.SECONDS);
                if (chunk == null) {
                    break;
                }
                out.write(chunk);
            }
            assertArrayEquals(sysex, out.toByteArray());
        }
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
}
