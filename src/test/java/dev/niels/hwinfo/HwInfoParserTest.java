package dev.niels.hwinfo;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.Test;

class HwInfoParserTest {
    private static final int HEADER = 48;
    private static final int SENSOR_V2 = 392;
    private static final int READING_V2 = 460;
    private static final int READING_V1 = 316;

    @Test
    void readsVersion2ByTheHeadersOffsets() {
        var m = memory(SENSOR_V2, READING_V2, 2);
        sensor(m, 0, 0xF0000300, 1, "CPU [#0]", "My CPU");
        reading(m, 0, READING_V2, 1, 0, 0x1000000, "CPU (Tctl/Tdie)", "°C", 71.75);
        reading(m, 1, READING_V2, 3, 0, 0x3000000, "Pump", "RPM", 1800);

        var readings = HwInfoParser.parse(m);

        assertEquals(2, readings.size());
        var temp = readings.getFirst();
        assertEquals(0xF0000300, temp.sensorId());
        assertEquals(1, temp.sensorInstance());
        assertEquals("My CPU", temp.sensorName());
        assertEquals(0x1000000, temp.readingId());
        assertEquals(HwInfoReading.Type.TEMPERATURE, temp.type());
        assertEquals("CPU (Tctl/Tdie)", temp.label());
        assertEquals("°C", temp.unit());
        assertEquals(71.75, temp.value());
        assertEquals(HwInfoReading.Type.FAN, readings.get(1).type());
    }

    @Test
    void readsVersion1AnsiNames() {
        var m = memory(264, READING_V1, 1);
        sensor(m, 0, 7, 0, "Board", null);
        reading(m, 0, READING_V1, 1, 0, 2, "Coolant", "°C", 31.5);

        var reading = HwInfoParser.parse(m).getFirst();

        assertEquals("Board", reading.sensorName());
        assertEquals("Coolant", reading.label());
        assertEquals("°C", reading.unit());
    }

    @Test
    void nothingWhileHwInfoIsNotSharing() {
        var m = memory(SENSOR_V2, READING_V2, 1);
        m.putInt(0, 0x44414544); // "DEAD"
        assertTrue(HwInfoParser.parse(m).isEmpty());
    }

    @Test
    void nothingWhenTheMemoryIsCutShort() {
        var m = memory(SENSOR_V2, READING_V2, 1);
        assertTrue(HwInfoParser.parse(m.slice(0, HEADER + 10)).isEmpty());
    }

    private static ByteBuffer memory(int sensorSize, int readingSize, int readings) {
        var readingOffset = HEADER + sensorSize;
        var m = ByteBuffer.allocate(readingOffset + readingSize * readings).order(ByteOrder.LITTLE_ENDIAN);
        m.putInt(0, HwInfoParser.SIGNATURE_ACTIVE);
        m.putInt(4, sensorSize >= SENSOR_V2 ? 2 : 1);
        m.putInt(20, HEADER);
        m.putInt(24, sensorSize);
        m.putInt(28, 1);
        m.putInt(32, readingOffset);
        m.putInt(36, readingSize);
        m.putInt(40, readings);
        return m;
    }

    private static void sensor(ByteBuffer m, int index, int id, int instance, String orig, String utfUser) {
        var at = HEADER + index * m.getInt(24);
        m.putInt(at, id);
        m.putInt(at + 4, instance);
        put(m, at + 8, orig, Charset.forName("windows-1252"));
        if (utfUser != null) {
            put(m, at + 264, utfUser, StandardCharsets.UTF_8);
        }
    }

    private static void reading(ByteBuffer m, int index, int size, int type, int sensor, int id, String label, String unit, double value) {
        var at = m.getInt(32) + index * size;
        m.putInt(at, type);
        m.putInt(at + 4, sensor);
        m.putInt(at + 8, id);
        var ansi = Charset.forName("windows-1252");
        put(m, at + 12, label, ansi);
        put(m, at + 268, unit, ansi);
        m.putDouble(at + 284, value);
        if (size >= READING_V2) {
            put(m, at + 316, label, StandardCharsets.UTF_8);
            put(m, at + 444, unit, StandardCharsets.UTF_8);
        }
    }

    private static void put(ByteBuffer m, int at, String text, Charset charset) {
        m.put(at, text.getBytes(charset));
    }
}
