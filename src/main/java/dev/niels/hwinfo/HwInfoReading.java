package dev.niels.hwinfo;

/**
 * One reading HWiNFO publishes: a temperature, voltage, fan speed, … of one of its sensors. {@code sensorId},
 * {@code sensorInstance} and {@code readingId} together name the reading across HWiNFO restarts; its index in the
 * shared memory does not.
 */
public record HwInfoReading(int sensorId, int sensorInstance, String sensorName, int readingId, Type type, String label, String unit, double value) {
    /** HWiNFO's {@code SENSOR_READING_TYPE}, in its order. */
    public enum Type {
        NONE, TEMPERATURE, VOLTAGE, FAN, CURRENT, POWER, CLOCK, USAGE, OTHER;

        static Type of(int value) {
            var all = values();
            return value >= 0 && value < all.length ? all[value] : OTHER;
        }
    }
}
