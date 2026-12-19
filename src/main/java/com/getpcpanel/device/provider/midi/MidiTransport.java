package com.getpcpanel.device.provider.midi;

import java.util.List;

/**
 * The MIDI transport seam: each build OS has one implementation over its own MIDI API, and tests use an in-memory
 * fake, so the MIDI provider runs end-to-end without a device.
 *
 * <p>A port is one MIDI device: its input and output, paired when the OS lists them apart (see
 * {@link MidiPortPairing}). The transport only moves bytes; decoding stays in {@link MidiProtocol}.
 */
public interface MidiTransport {
    /** The MIDI devices present now. Never throws: an unavailable MIDI API lists nothing. */
    List<MidiPortInfo> listPorts();

    /**
     * Opens the port {@code id} and delivers what it receives to {@code listener} until closed. Throws
     * {@link IllegalStateException} when the port is gone or can't be opened (on Windows, when another program holds
     * it).
     */
    MidiConnection open(String id, MidiListener listener);

    /** A MIDI device; {@code id} is stable while it stays plugged in and is the persistence key. */
    record MidiPortInfo(String id, String name, boolean input, boolean output) {
    }

    /** A short MIDI message: status and up to two data bytes (unused ones are 0). */
    record MidiMessage(int status, int data1, int data2) {
    }

    /** Receives a port's input, on a thread of the transport's own. */
    interface MidiListener {
        void onShort(MidiMessage message);

        /** A complete system-exclusive message, {@code F0} to {@code F7} inclusive. */
        default void onSysex(byte[] data) {
        }

        /** The port failed while open; best-effort, a backend may only notice on the next enumeration. */
        default void onError(Throwable t) {
        }
    }

    /** An open port. */
    interface MidiConnection extends AutoCloseable {
        String deviceId();

        boolean isOpen();

        /** Whether the port has an output; sending to a port without one does nothing. */
        boolean canSend();

        void send(MidiMessage message);

        /** Sends a complete system-exclusive message, {@code F0} to {@code F7} inclusive. */
        void sendSysex(byte[] data);

        /** Closes the port; closing again does nothing. */
        @Override
        void close();
    }
}
