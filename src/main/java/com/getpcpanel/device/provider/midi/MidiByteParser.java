package com.getpcpanel.device.provider.midi;

import java.io.ByteArrayOutputStream;

import com.getpcpanel.device.provider.midi.MidiTransport.MidiListener;
import com.getpcpanel.device.provider.midi.MidiTransport.MidiMessage;

import lombok.extern.log4j.Log4j2;

/**
 * Turns a raw MIDI byte stream into messages, for the transports whose API hands over bytes (WinMM's SysEx buffers,
 * ALSA's decoded events, CoreMIDI's packets). It follows running status for channel messages, which any system common
 * message clears; delivers realtime bytes (clock, start, stop…) at once, even inside a SysEx and without disturbing
 * running status; collects a SysEx across feeds until its {@code F7} and drops one over {@link #MAX_SYSEX} bytes; and
 * ignores data bytes that have no status. One parser per input, fed from one thread.
 */
@Log4j2
public final class MidiByteParser {
    /** The longest SysEx delivered; longer ones are dropped. */
    public static final int MAX_SYSEX = 64 * 1024;
    private static final int SYSEX_START = 0xF0;
    private static final int SYSEX_END = 0xF7;

    private final MidiListener out;
    private final ByteArrayOutputStream sysex = new ByteArrayOutputStream();
    private boolean inSysex;
    private boolean sysexOverflow;
    private int status;
    private int expected;
    private final int[] data = new int[2];
    private int count;

    public MidiByteParser(MidiListener out) {
        this.out = out;
    }

    public void feed(byte[] bytes, int offset, int length) {
        for (var i = offset; i < offset + length; i++) {
            accept(bytes[i] & 0xFF);
        }
    }

    /** Forgets a partial message, for a stream that restarts. */
    public void reset() {
        endSysex();
        status = 0;
        count = 0;
    }

    private void accept(int b) {
        if (b >= 0xF8) {
            out.onShort(new MidiMessage(b, 0, 0));
            return;
        }
        if (inSysex) {
            if (b < 0x80) {
                appendSysex(b);
                return;
            }
            if (b == SYSEX_END) {
                appendSysex(b);
                deliverSysex();
                return;
            }
            endSysex();
        }
        if (b >= 0x80) {
            startStatus(b);
            return;
        }
        if (status == 0) {
            return;
        }
        data[count++] = b;
        if (count == expected) {
            out.onShort(new MidiMessage(status, data[0], expected > 1 ? data[1] : 0));
            count = 0;
            if (status >= 0xF0) {
                status = 0;
            }
        }
    }

    private void startStatus(int b) {
        count = 0;
        if (b == SYSEX_START) {
            status = 0;
            inSysex = true;
            sysexOverflow = false;
            sysex.reset();
            sysex.write(b);
            return;
        }
        if (b == SYSEX_END) {
            status = 0;
            return;
        }
        var length = dataLength(b);
        if (length == 0) {
            status = 0;
            out.onShort(new MidiMessage(b, 0, 0));
            return;
        }
        status = b;
        expected = length;
    }

    private void appendSysex(int b) {
        if (sysexOverflow) {
            return;
        }
        if (sysex.size() >= MAX_SYSEX) {
            sysexOverflow = true;
            log.debug("Dropping a SysEx message longer than {} bytes", MAX_SYSEX);
            return;
        }
        sysex.write(b);
    }

    private void deliverSysex() {
        var overflow = sysexOverflow;
        var message = sysex.toByteArray();
        endSysex();
        if (!overflow) {
            out.onSysex(message);
        }
    }

    private void endSysex() {
        inSysex = false;
        sysexOverflow = false;
        sysex.reset();
    }

    /** The bytes of a short message: status plus as many data bytes as its status has. */
    public static byte[] encode(MidiMessage message) {
        var length = dataLength(message.status());
        var bytes = new byte[1 + length];
        bytes[0] = (byte) message.status();
        if (length > 0) {
            bytes[1] = (byte) (message.data1() & 0x7F);
        }
        if (length > 1) {
            bytes[2] = (byte) (message.data2() & 0x7F);
        }
        return bytes;
    }

    private static int dataLength(int status) {
        return switch (status & 0xF0) {
            case 0xC0, 0xD0 -> 1;
            case 0xF0 -> switch (status) {
                case 0xF1, 0xF3 -> 1;
                case 0xF2 -> 2;
                default -> 0;
            };
            default -> 2;
        };
    }
}
