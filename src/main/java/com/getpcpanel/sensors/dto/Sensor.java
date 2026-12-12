package com.getpcpanel.sensors.dto;

import io.quarkus.runtime.annotations.RegisterForReflection;

/**
 * One hardware reading a sensor light can show.
 *
 * @param id    stable across restarts: what a light stores
 * @param name  what the reading is ("CPU load", "CPU (Tctl/Tdie)")
 * @param group where it comes from ("System", or the HWiNFO/hwmon sensor holding it)
 * @param unit  "%", "°C", "RPM", … (may be empty)
 */
@RegisterForReflection(targets = { Sensor.class, Sensor[].class })
public record Sensor(String id, String name, String group, String unit, double value) {
}
