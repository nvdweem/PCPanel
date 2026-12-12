package dev.niels.hwinfo;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Reads HWiNFO's sensor shared memory ({@code HWiNFO_SENSORS_SHARED_MEM2}, packed, little-endian). Every section is
 * found through the header's own offsets and element sizes, which grow at the end between HWiNFO versions; the UTF-8
 * names (version 2) are used when the elements are large enough to hold them, else the ANSI ones.
 */
public final class HwInfoParser {
    /** {@code "HWiS"} read as a little-endian DWORD: HWiNFO is publishing. */
    static final int SIGNATURE_ACTIVE = 0x53695748;
    /** The header up to and including {@code dwNumReadingElements}. */
    static final int HEADER_SIZE = 44;

    private static final int NAME_LEN = 128;
    private static final int UNIT_LEN = 16;
    private static final Charset ANSI = Charset.forName("windows-1252");

    // Sensor element
    private static final int S_ID = 0;
    private static final int S_INST = 4;
    private static final int S_NAME_ORIG = 8;
    private static final int S_NAME_USER = S_NAME_ORIG + NAME_LEN;
    private static final int S_UTF_NAME_USER = S_NAME_USER + NAME_LEN;

    // Reading element
    private static final int R_TYPE = 0;
    private static final int R_SENSOR_INDEX = 4;
    private static final int R_ID = 8;
    private static final int R_LABEL_ORIG = 12;
    private static final int R_LABEL_USER = R_LABEL_ORIG + NAME_LEN;
    private static final int R_UNIT = R_LABEL_USER + NAME_LEN;
    private static final int R_VALUE = R_UNIT + UNIT_LEN;
    private static final int R_UTF_LABEL_USER = R_VALUE + 4 * Double.BYTES;
    private static final int R_UTF_UNIT = R_UTF_LABEL_USER + NAME_LEN;

    private HwInfoParser() {
    }

    /** The number of bytes from the start of the memory that hold every section the header describes. */
    public static long requiredSize(ByteBuffer header) {
        var h = header.duplicate().order(ByteOrder.LITTLE_ENDIAN);
        if (h.limit() < HEADER_SIZE) {
            return HEADER_SIZE;
        }
        var sensors = unsigned(h.getInt(20)) + unsigned(h.getInt(24)) * unsigned(h.getInt(28));
        var readings = unsigned(h.getInt(32)) + unsigned(h.getInt(36)) * unsigned(h.getInt(40));
        return Math.max(HEADER_SIZE, Math.max(sensors, readings));
    }

    /** Every reading, or none when HWiNFO is not publishing (its signature reads {@code DEAD}) or the memory is cut short. */
    public static List<HwInfoReading> parse(ByteBuffer memory) {
        var m = memory.duplicate().order(ByteOrder.LITTLE_ENDIAN);
        if (m.limit() < HEADER_SIZE || m.getInt(0) != SIGNATURE_ACTIVE || requiredSize(m) > m.limit()) {
            return List.of();
        }
        var sensorOffset = m.getInt(20);
        var sensorSize = m.getInt(24);
        var sensorCount = m.getInt(28);
        var readingOffset = m.getInt(32);
        var readingSize = m.getInt(36);
        var readingCount = m.getInt(40);
        if (sensorSize < S_UTF_NAME_USER || readingSize < R_UTF_LABEL_USER) {
            return List.of();
        }

        var sensorNames = new String[sensorCount];
        var sensorIds = new int[sensorCount];
        var sensorInstances = new int[sensorCount];
        for (var i = 0; i < sensorCount; i++) {
            var at = sensorOffset + i * sensorSize;
            sensorIds[i] = m.getInt(at + S_ID);
            sensorInstances[i] = m.getInt(at + S_INST);
            sensorNames[i] = name(m, at, sensorSize, S_UTF_NAME_USER, S_NAME_USER, S_NAME_ORIG, NAME_LEN);
        }

        var result = new ArrayList<HwInfoReading>(readingCount);
        for (var i = 0; i < readingCount; i++) {
            var at = readingOffset + i * readingSize;
            var sensor = m.getInt(at + R_SENSOR_INDEX);
            if (sensor < 0 || sensor >= sensorCount) {
                continue;
            }
            var label = name(m, at, readingSize, R_UTF_LABEL_USER, R_LABEL_USER, R_LABEL_ORIG, NAME_LEN);
            var unit = readingSize >= R_UTF_UNIT + UNIT_LEN ? text(m, at + R_UTF_UNIT, UNIT_LEN, StandardCharsets.UTF_8) : text(m, at + R_UNIT, UNIT_LEN, ANSI);
            result.add(new HwInfoReading(sensorIds[sensor], sensorInstances[sensor], sensorNames[sensor], m.getInt(at + R_ID),
                    HwInfoReading.Type.of(m.getInt(at + R_TYPE)), label, unit, m.getDouble(at + R_VALUE)));
        }
        return result;
    }

    /** The user's name in UTF-8 when the element holds it, else the user's ANSI name, else the original one. */
    private static String name(ByteBuffer m, int at, int size, int utfUser, int ansiUser, int ansiOrig, int len) {
        if (size >= utfUser + len) {
            var utf = text(m, at + utfUser, len, StandardCharsets.UTF_8);
            if (!utf.isEmpty()) {
                return utf;
            }
        }
        var user = text(m, at + ansiUser, len, ANSI);
        return user.isEmpty() ? text(m, at + ansiOrig, len, ANSI) : user;
    }

    /** A NUL-terminated string in a fixed-size field. */
    private static String text(ByteBuffer m, int at, int len, Charset charset) {
        var end = 0;
        while (end < len && m.get(at + end) != 0) {
            end++;
        }
        var bytes = new byte[end];
        m.get(at, bytes);
        return new String(bytes, charset).trim();
    }

    private static long unsigned(int value) {
        return Integer.toUnsignedLong(value);
    }
}
