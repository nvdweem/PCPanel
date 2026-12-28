package com.getpcpanel.device.provider.midi.template;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Optional;

import javax.annotation.Nullable;

import com.getpcpanel.device.provider.midi.MidiTransport.MidiMessage;
import com.getpcpanel.device.provider.midi.template.MidiTemplate.ControlKind;
import com.getpcpanel.device.provider.midi.template.MidiTemplate.InputBinding;
import com.getpcpanel.device.provider.midi.template.MidiTemplate.InputType;
import com.getpcpanel.device.provider.midi.template.MidiTemplate.RelativeEncoding;

/**
 * What one control of a device sent while learning (one message kind, channel and number), and the kind of control and
 * input binding that most likely explain it. The person building the template confirms or changes the guess.
 */
public final class LearnedSource {
    private static final int KEPT = 32;

    private final String key;
    private final String type;
    private final int channel;
    private final int number;
    private final Deque<Integer> values = new ArrayDeque<>();
    private int count;
    private int lastValue;

    public LearnedSource(String key) {
        this.key = key;
        var parts = key.split(":");
        type = parts[0];
        channel = Integer.parseInt(parts[1]);
        number = Integer.parseInt(parts[2]);
    }

    /** The source a message comes from ({@code cc:0:7}, {@code note:0:94}, {@code pb:1:0}, {@code pc:2:5}); empty for system messages. */
    public static Optional<String> keyOf(MidiMessage message) {
        var channel = message.status() & 0x0F;
        return switch (message.status() & 0xF0) {
            case 0x80, 0x90 -> Optional.of("note:" + channel + ":" + message.data1());
            case 0xB0 -> Optional.of("cc:" + channel + ":" + message.data1());
            case 0xE0 -> Optional.of("pb:" + channel + ":0");
            case 0xC0 -> Optional.of("pc:" + channel + ":" + message.data1());
            default -> Optional.empty();
        };
    }

    public synchronized void add(MidiMessage message) {
        var value = switch (type) {
            case "pb" -> message.data2() << 7 | message.data1();
            case "pc" -> message.data1();
            case "note" -> (message.status() & 0xF0) == 0x80 ? 0 : message.data2();
            default -> message.data2();
        };
        lastValue = value;
        count++;
        values.addLast(value);
        if (values.size() > KEPT) {
            values.removeFirst();
        }
    }

    public String key() {
        return key;
    }

    public synchronized int count() {
        return count;
    }

    /** The last value it sent: 0..127, 0..16383 for pitch bend. */
    public synchronized int lastValue() {
        return lastValue;
    }

    public synchronized ControlKind kind() {
        return switch (type) {
            case "pb" -> ControlKind.fader;
            case "note", "pc" -> ControlKind.button;
            default -> onOff() ? ControlKind.button : relative() != null ? ControlKind.encoder : ControlKind.knob;
        };
    }

    public synchronized InputBinding binding() {
        return switch (type) {
            case "pb" -> new InputBinding(InputType.pitchBend, channel, 0, null, null, null);
            case "note" -> new InputBinding(InputType.note, channel, number, null, null, null);
            case "pc" -> new InputBinding(InputType.programChange, channel, number, null, null, null);
            default -> onOff() ? new InputBinding(InputType.ccButton, channel, number, null, null, null)
                    : new InputBinding(InputType.cc, channel, number, relative(), null, null);
        };
    }

    private boolean onOff() {
        return !values.isEmpty() && values.stream().allMatch(v -> v == 0 || v == 127);
    }

    /**
     * The relative encoding these values fit, or null for an absolute control. A relative control never sends 0 or 64
     * (no movement); a long one-way run of different values is a knob being turned, and values on one side only make an
     * encoder only when they are small ticks, mostly the smallest. Up ticks lie near 0; down ticks near 64 are sign-magnitude, near 128 two's complement;
     * ticks on both sides of 64 that jump across it are binary offset.
     */
    @Nullable
    private RelativeEncoding relative() {
        var list = List.copyOf(values);
        if (list.isEmpty() || list.contains(0) || list.contains(64) || (list.stream().distinct().count() >= 4 && monotonic(list))) {
            return null;
        }
        var low = list.stream().filter(v -> v < 64).toList();
        var high = list.stream().filter(v -> v > 64).toList();
        if (!low.isEmpty() && !high.isEmpty()) {
            if (crossesTheMiddle(list) && low.stream().allMatch(v -> v >= 48) && high.stream().allMatch(v -> v <= 80)) {
                return RelativeEncoding.binaryOffset;
            }
            if (low.stream().allMatch(v -> v <= 47)) {
                var nearMax = high.stream().filter(v -> v >= 96).count();
                return nearMax * 2 > high.size() ? RelativeEncoding.twosComplement : RelativeEncoding.signMagnitude;
            }
            return null;
        }
        // one way only: small ticks, mostly the smallest one (an encoder turned slowly), else a knob moving within a range
        if (!low.isEmpty()) {
            return low.stream().allMatch(v -> v <= 15) && mostly(list, 1) ? RelativeEncoding.signMagnitude : null; // the encodings agree going up
        }
        if (high.stream().allMatch(v -> v >= 113) && mostly(list, 127)) {
            return RelativeEncoding.twosComplement;
        }
        return high.stream().allMatch(v -> v <= 79) && mostly(list, 65) ? RelativeEncoding.signMagnitude : null;
    }

    /** Whether {@code value} is the most common value and at least a third of them. */
    private static boolean mostly(List<Integer> list, int value) {
        var counts = new HashMap<Integer, Integer>();
        list.forEach(v -> counts.merge(v, 1, Integer::sum));
        var count = counts.getOrDefault(value, 0);
        return count * 3 >= list.size() && counts.values().stream().allMatch(c -> c <= count);
    }

    private static boolean monotonic(List<Integer> list) {
        var up = true;
        var down = true;
        for (var i = 1; i < list.size(); i++) {
            up &= list.get(i) >= list.get(i - 1);
            down &= list.get(i) <= list.get(i - 1);
        }
        return up || down;
    }

    /** Whether two values in a row lie on either side of 64, which an absolute control turned slowly passes through. */
    private static boolean crossesTheMiddle(List<Integer> list) {
        for (var i = 1; i < list.size(); i++) {
            if ((list.get(i - 1) < 64) != (list.get(i) < 64)) {
                return true;
            }
        }
        return false;
    }
}
