package com.getpcpanel.sensors;

import java.util.List;

import com.getpcpanel.sensors.dto.Sensor;

/**
 * Somewhere hardware readings come from. {@link SensorService} calls {@link #read()} from one thread at a time, at most
 * about once a second, so a source may keep state between calls (a load is the change since the previous call). A
 * source lists only what it can read right now: nothing at all when its tool is not running.
 */
public interface SensorSource {
    List<Sensor> read();
}
