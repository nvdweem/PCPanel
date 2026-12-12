package com.getpcpanel.sensors;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.getpcpanel.sensors.dto.Sensor;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Any;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;
import lombok.extern.log4j.Log4j2;

/**
 * Every hardware reading this build can read, from all {@link SensorSource}s, by id. Reading is on demand: the sensor
 * lights ask about once a second while one shows, the UI while its picker is open, and a reading taken less than
 * {@link #MAX_AGE_MS} ago is handed out again rather than read twice.
 */
@Log4j2
@ApplicationScoped
public class SensorService {
    static final long MAX_AGE_MS = 900;

    @Inject @Any Instance<SensorSource> sources;

    private Map<String, Sensor> latest = Map.of();
    private long readAt;

    /** The current readings by id, in the order the sources list them. */
    public synchronized Map<String, Sensor> current() {
        var now = System.currentTimeMillis();
        if (now - readAt >= MAX_AGE_MS) {
            latest = readAll();
            readAt = now;
        }
        return latest;
    }

    public List<Sensor> list() {
        return new ArrayList<>(current().values());
    }

    private Map<String, Sensor> readAll() {
        var result = new LinkedHashMap<String, Sensor>();
        for (var source : sources) {
            try {
                for (var sensor : source.read()) {
                    result.putIfAbsent(sensor.id(), sensor);
                }
            } catch (Throwable t) {
                log.debug("Unable to read sensors from {}", source.getClass().getSimpleName(), t);
            }
        }
        return result;
    }
}
