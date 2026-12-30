package com.getpcpanel.device.provider.midi.platform.linux;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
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
import com.sun.jna.Memory;
import com.sun.jna.Pointer;
import com.sun.jna.ptr.PointerByReference;

/**
 * Round-trips messages between {@link AlsaMidiTransport} and a second sequencer client the test creates to stand in for
 * a controller. Run with {@code -Dpcpanel.miditest=true} on a desktop Linux with the ALSA sequencer
 * ({@code /dev/snd/seq}); WSL's kernel and GitHub's Linux runners have no sound support.
 */
@EnabledOnOs(OS.LINUX)
@EnabledIfSystemProperty(named = "pcpanel.miditest", matches = "true")
class AlsaMidiTransportLoopbackTest {
    private static final String DEVICE = "PCPanel test device";
    private static final AlsaSeq ALSA = AlsaSeq.INSTANCE;
    private static Pointer seq;
    private static int port;
    private static Pointer encoder;
    private static Pointer decoder;
    private final AlsaMidiTransport transport = new AlsaMidiTransport();

    @BeforeAll
    static void createDevice() {
        var handle = new PointerByReference();
        assertEquals(0, ALSA.snd_seq_open(handle, "default", AlsaSeq.SND_SEQ_OPEN_DUPLEX, 0));
        seq = handle.getValue();
        ALSA.snd_seq_set_client_name(seq, DEVICE);
        port = createPort();
        var dev = new PointerByReference();
        ALSA.snd_midi_event_new(65536, dev);
        encoder = dev.getValue();
        ALSA.snd_midi_event_new(65536, dev);
        decoder = dev.getValue();
        ALSA.snd_midi_event_no_status(decoder, 1);
    }

    private static int createPort() {
        return ALSA.snd_seq_create_simple_port(seq, DEVICE,
                AlsaSeq.CAP_READ | AlsaSeq.CAP_WRITE | AlsaSeq.CAP_SUBS_READ | AlsaSeq.CAP_SUBS_WRITE,
                AlsaSeq.TYPE_MIDI_GENERIC | AlsaSeq.TYPE_APPLICATION);
    }

    @AfterAll
    static void closeDevice() {
        ALSA.snd_midi_event_free(encoder);
        ALSA.snd_midi_event_free(decoder);
        ALSA.snd_seq_close(seq);
    }

    private String deviceId() {
        return transport.listPorts().stream().filter(p -> p.name().equals(DEVICE)).findFirst().orElseThrow().id();
    }

    private static void sendFromDevice(byte[] data) {
        var event = new Memory(AlsaSeq.EVENT_SIZE);
        event.clear();
        ALSA.snd_midi_event_reset_encode(encoder);
        ALSA.snd_midi_event_encode(encoder, data, data.length, event);
        event.setByte(AlsaSeq.EVENT_OFFSET_QUEUE, (byte) AlsaSeq.QUEUE_DIRECT);
        event.setByte(AlsaSeq.EVENT_OFFSET_SOURCE_PORT, (byte) port);
        event.setByte(AlsaSeq.EVENT_OFFSET_DEST_CLIENT, (byte) AlsaSeq.ADDRESS_SUBSCRIBERS);
        event.setByte(AlsaSeq.EVENT_OFFSET_DEST_PORT, (byte) AlsaSeq.ADDRESS_UNKNOWN);
        assertTrue(ALSA.snd_seq_event_output_direct(seq, event) >= 0);
    }

    /** Reads what the device receives until {@code expected} bytes arrived (SysEx may come in chunks). */
    private static byte[] readFromDevice(int expected) {
        var out = new ByteArrayOutputStream();
        var buffer = new byte[65536];
        while (out.size() < expected) {
            var ref = new PointerByReference();
            if (ALSA.snd_seq_event_input(seq, ref) < 0) {
                break;
            }
            var length = ALSA.snd_midi_event_decode(decoder, buffer, buffer.length, ref.getValue());
            if (length > 0) {
                out.write(buffer, 0, (int) length);
            }
        }
        return out.toByteArray();
    }

    @Test
    void listsVirtualDevice() {
        var info = transport.listPorts().stream().filter(p -> p.name().equals(DEVICE)).findFirst().orElseThrow();

        assertTrue(info.input());
        assertTrue(info.output());
    }

    @Test
    void shortMessageReachesListener() throws Exception {
        var received = new LinkedBlockingQueue<MidiMessage>();
        try (var connection = transport.open(deviceId(), received::add)) {
            sendFromDevice(new byte[] { (byte) 0xB0, 0x07, 0x64 });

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
            sendFromDevice(sysex);

            assertArrayEquals(sysex, received.poll(2, TimeUnit.SECONDS));
        }
    }

    @Test
    void sentShortAndSysexReachDevice() {
        var sysex = sysex(300);
        try (var connection = transport.open(deviceId(), m -> { })) {
            assertTrue(connection.canSend());
            connection.send(new MidiMessage(0x90, 60, 127));
            connection.sendSysex(sysex);

            assertArrayEquals(new byte[] { (byte) 0x90, 60, 127 }, readFromDevice(3));
            assertArrayEquals(sysex, readFromDevice(sysex.length));
        }
    }

    @Test
    void endsAConnectionWhoseDeviceCameBackUnderTheSameNumber() {
        var errors = new java.util.concurrent.atomic.AtomicInteger();
        try (var connection = transport.open(deviceId(), new MidiListener() {
            @Override
            public void onShort(MidiMessage message) {
            }

            @Override
            public void onError(Throwable t) {
                errors.incrementAndGet();
            }
        })) {
            transport.listPorts();
            assertTrue(connection.isOpen(), "a device that stayed keeps its connection");

            assertEquals(0, ALSA.snd_seq_delete_simple_port(seq, port));
            assertEquals(port, createPort(), "the same address as before");
            transport.listPorts();

            assertFalse(connection.isOpen());
            assertEquals(1, errors.get());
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

    private static byte[] sysex(int length) {
        var data = new byte[length];
        data[0] = (byte) 0xF0;
        for (var i = 1; i < length - 1; i++) {
            data[i] = (byte) (i & 0x7F);
        }
        data[length - 1] = (byte) 0xF7;
        return Arrays.copyOf(data, length);
    }
}
