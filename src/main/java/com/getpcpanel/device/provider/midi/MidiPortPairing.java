package com.getpcpanel.device.provider.midi;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.function.BiPredicate;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.regex.Pattern;

import javax.annotation.Nullable;

/**
 * Pairs a MIDI API's separate input and output ports into one port per device. WinMM lists a device's input and output
 * as unrelated entries that only share a name, and some drivers name them {@code MIDIIN2 (X)} / {@code MIDIOUT2 (X)} or
 * {@code X In} / {@code X Out}; this matches exact names first, then names with those decorations removed. A port
 * without a partner stands alone. Ports keep their enumeration order, and a second, third… device with the same name
 * gets the id {@code "<name> #2"}, {@code "<name> #3"}, so two identical controllers stay apart.
 */
public final class MidiPortPairing {
    private static final Pattern WINDOWS_PREFIX = Pattern.compile("^MIDI(?:IN|OUT)\\d*\\s*\\((.*)\\)$", Pattern.CASE_INSENSITIVE);
    private static final Pattern DIRECTION_SUFFIX = Pattern.compile("\\s+(?:in|out|input|output)$", Pattern.CASE_INSENSITIVE);

    private MidiPortPairing() {
    }

    /** One port as the MIDI API lists it; {@code handle} is whatever the backend needs to open it. */
    public record RawPort(String name, Object handle) {
    }

    /** A device's paired ports: at least one of {@code in} and {@code out} is set. */
    public record Paired(String id, String name, @Nullable RawPort in, @Nullable RawPort out) {
    }

    public static List<Paired> pair(List<RawPort> inputs, List<RawPort> outputs) {
        return pair(inputs, outputs, (in, out) -> false);
    }

    /**
     * Pairs as {@link #pair(List, List)}, but an output that {@code samePhysical} says belongs to the same device as an
     * input (macOS: the same entity) goes with that input before any name is compared.
     */
    public static List<Paired> pair(List<RawPort> inputs, List<RawPort> outputs, BiPredicate<RawPort, RawPort> samePhysical) {
        var unpairedOutputs = new ArrayList<>(outputs);
        var pairs = new ArrayList<RawPort[]>();
        for (var in : inputs) {
            pairs.add(new RawPort[] { in, takeFirst(unpairedOutputs, out -> samePhysical.test(in, out)) });
        }
        for (var pair : pairs) {
            if (pair[1] != null) {
                continue;
            }
            var in = pair[0];
            var out = take(unpairedOutputs, in.name(), RawPort::name);
            if (out == null) {
                out = take(unpairedOutputs, baseName(in.name()), o -> baseName(o.name()));
            }
            pair[1] = out;
        }
        for (var out : unpairedOutputs) {
            pairs.add(new RawPort[] { null, out });
        }

        var seen = new HashMap<String, Integer>();
        var result = new ArrayList<Paired>(pairs.size());
        for (var pair : pairs) {
            var name = pair[0] != null ? pair[0].name() : pair[1].name();
            var count = seen.merge(name, 1, Integer::sum);
            result.add(new Paired(count == 1 ? name : name + " #" + count, name, pair[0], pair[1]));
        }
        return result;
    }

    /** The name without Windows' {@code MIDIIN2 (…)} wrapper and a trailing In/Out, lower case, for matching. */
    static String baseName(String name) {
        var trimmed = name.trim();
        var windows = WINDOWS_PREFIX.matcher(trimmed);
        if (windows.matches()) {
            trimmed = windows.group(1).trim();
        }
        return DIRECTION_SUFFIX.matcher(trimmed).replaceFirst("").toLowerCase(Locale.ROOT);
    }

    @Nullable
    private static RawPort take(List<RawPort> candidates, String key, Function<RawPort, String> keyOf) {
        return takeFirst(candidates, candidate -> keyOf.apply(candidate).equals(key));
    }

    @Nullable
    private static RawPort takeFirst(List<RawPort> candidates, Predicate<RawPort> match) {
        for (var it = candidates.iterator(); it.hasNext(); ) {
            var candidate = it.next();
            if (match.test(candidate)) {
                it.remove();
                return candidate;
            }
        }
        return null;
    }
}
