package com.getpcpanel.device.provider.midi.platform.osx;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.function.Predicate;

import com.sun.jna.Platform;
import com.sun.jna.platform.mac.CoreFoundation.CFStringRef;
import com.sun.jna.ptr.IntByReference;

/**
 * A MIDI device made of a virtual CoreMIDI source and destination, which other programs see as they see a controller. It
 * keeps every message it is sent. {@link #unplug} and {@link #plugIn} take it away and bring it back.
 */
final class VirtualMidiDevice implements AutoCloseable {
    private static final CoreMidi MIDI = CoreMidi.INSTANCE;

    /** One message the device was sent, as hex, and when. */
    record Received(String hex, long nanos) {
    }

    private final String name;
    private final int client;
    // Held so the callback is not collected while CoreMIDI can call it.
    private final CoreMidi.MIDIReadProc readProc = (list, refCon, connRefCon) ->
            MidiPacketList.forEachPacket(list, this::receive, Platform.isARM());
    private final List<Received> received = new ArrayList<>();
    private int source;
    private int destination;

    VirtualMidiDevice(String name) {
        this.name = name;
        var ref = new IntByReference();
        assertEquals(0, MIDI.MIDIClientCreate(CFStringRef.createCFString("Test of " + name), null, null, ref));
        client = ref.getValue();
        plugIn();
    }

    void plugIn() {
        var ref = new IntByReference();
        assertEquals(0, MIDI.MIDISourceCreate(client, CFStringRef.createCFString(name), ref));
        source = ref.getValue();
        assertEquals(0, MIDI.MIDIDestinationCreate(client, CFStringRef.createCFString(name), readProc, null, ref));
        destination = ref.getValue();
    }

    void unplug() {
        MIDI.MIDIEndpointDispose(source);
        MIDI.MIDIEndpointDispose(destination);
        source = 0;
        destination = 0;
    }

    void send(int... bytes) {
        var data = new byte[bytes.length];
        for (var i = 0; i < bytes.length; i++) {
            data[i] = (byte) bytes[i];
        }
        assertEquals(0, MIDI.MIDIReceived(source, MidiPacketList.of(data, 0, data.length)));
    }

    /** A packet can hold several messages; each is kept on its own, a SysEx up to its F7. */
    private synchronized void receive(byte[] packet) {
        var now = System.nanoTime();
        for (var at = 0; at < packet.length; ) {
            var status = packet[at] & 0xFF;
            var end = at + (status >= 0xC0 && status < 0xE0 ? 2 : 3);
            if (status == 0xF0) {
                end = at + 1;
                while (end < packet.length && packet[end - 1] != (byte) 0xF7) {
                    end++;
                }
            }
            end = Math.min(end, packet.length);
            received.add(new Received(HexFormat.of().formatHex(packet, at, end), now));
            at = end;
        }
        notifyAll();
    }

    synchronized List<Received> received() {
        return List.copyOf(received);
    }

    synchronized void clear() {
        received.clear();
    }

    /** The first message since {@link #clear} that matches, waiting for it. */
    synchronized String await(String what, Duration patience, Predicate<String> match) throws InterruptedException {
        var deadline = System.nanoTime() + patience.toNanos();
        while (true) {
            for (var message : received) {
                if (match.test(message.hex())) {
                    return message.hex();
                }
            }
            var left = (deadline - System.nanoTime()) / 1_000_000;
            if (left <= 0) {
                throw new AssertionError("The device was not sent " + what + ", but: " + received.stream().map(Received::hex).distinct().limit(60).toList());
            }
            wait(left);
        }
    }

    @Override
    public void close() {
        if (source != 0) {
            unplug();
        }
        MIDI.MIDIClientDispose(client);
    }
}
