package com.getpcpanel.device.provider.midi.platform.osx;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.time.Duration;
import java.util.List;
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
import com.getpcpanel.device.provider.midi.MidiTransport.MidiPortInfo;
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

    @Test
    void keepsEveryMessageInOrder() throws Exception {
        var received = new LinkedBlockingQueue<MidiMessage>();
        try (var connection = transport.open(deviceId(), received::add)) {
            for (var i = 0; i < 5000; i++) {
                sendFromDevice(new byte[] { (byte) 0xE3, (byte) (i & 0x7F), (byte) (i >> 7) });
            }
            for (var i = 0; i < 5000; i++) {
                assertEquals(new MidiMessage(0xE3, i & 0x7F, i >> 7), received.poll(5, TimeUnit.SECONDS));
            }
        }
    }

    @Test
    void sendsASysexLongerThanOnePacketList() throws Exception {
        deviceReceived.clear();
        var sysex = sysex(3 * MidiPacketList.MAX_PACKET_DATA + 100);
        try (var connection = transport.open(deviceId(), m -> { })) {
            connection.sendSysex(sysex);

            var out = new ByteArrayOutputStream();
            while (out.size() < sysex.length) {
                var chunk = deviceReceived.poll(5, TimeUnit.SECONDS);
                if (chunk == null) {
                    break;
                }
                out.write(chunk);
            }
            assertArrayEquals(sysex, out.toByteArray());
        }
    }

    @Test
    void followsDevicesPluggedInAndOut() throws Exception {
        assertEquals(List.of(), idsOf("PCPanel twin"));
        try (var one = new VirtualMidiDevice("PCPanel twin"); var two = new VirtualMidiDevice("PCPanel twin")) {
            awaitIds("PCPanel twin", List.of("PCPanel twin", "PCPanel twin #2"));
            var received = new LinkedBlockingQueue<MidiMessage>();
            try (var connection = transport.open("PCPanel twin #2", received::add)) {
                one.send(0xB0, 1, 1);
                two.send(0xB0, 2, 2);
                assertEquals(new MidiMessage(0xB0, 2, 2), received.poll(2, TimeUnit.SECONDS));
                connection.send(new MidiMessage(0x90, 5, 127));
                assertEquals("90057f", two.await("a note", Duration.ofSeconds(2), m -> true));
                assertEquals(List.of(), one.received());
                two.unplug();
                connection.send(new MidiMessage(0x90, 5, 0)); // to a device that is gone: nothing happens
            }
            awaitIds("PCPanel twin", List.of("PCPanel twin"));
        }
        awaitIds("PCPanel twin", List.of());
    }

    @Test
    void endsTheConnectionOfADeviceThatWasReplaced() throws Exception {
        try (var twin = new VirtualMidiDevice("PCPanel again")) {
            awaitIds("PCPanel again", List.of("PCPanel again"));
            var ended = new LinkedBlockingQueue<Throwable>();
            var connection = transport.open("PCPanel again", new MidiListener() {
                @Override
                public void onShort(MidiMessage message) {
                }

                @Override
                public void onError(Throwable t) {
                    ended.add(t);
                }
            });
            transport.listPorts();
            assertTrue(connection.isOpen());
            twin.unplug();
            twin.plugIn();
            for (var i = 0; i < 50 && connection.isOpen(); i++) {
                transport.listPorts();
                Thread.sleep(100);
            }
            assertFalse(connection.isOpen());
            assertEquals(1, ended.size());
        }
    }

    private List<String> idsOf(String name) {
        return transport.listPorts().stream().filter(p -> p.name().equals(name)).map(MidiPortInfo::id).toList();
    }

    private void awaitIds(String name, List<String> ids) throws InterruptedException {
        for (var i = 0; i < 50 && !idsOf(name).equals(ids); i++) {
            Thread.sleep(100);
        }
        assertEquals(ids, idsOf(name));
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
