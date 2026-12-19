package com.getpcpanel.profile;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import jakarta.enterprise.context.ApplicationScoped;

/**
 * Which bank each control runs, by device and control: 0 is the control's own actions. Kept in memory only, so switching
 * a bank never writes the save; every run starts on the first bank.
 */
@ApplicationScoped
public class BankService {
    private record Key(String serial, int control) {
    }

    private final Map<Key, Integer> active = new ConcurrentHashMap<>();

    public int activeIndex(String serial, int control) {
        return active.getOrDefault(new Key(serial, control), 0);
    }

    public void setActive(String serial, int control, int index) {
        if (index <= 0) {
            active.remove(new Key(serial, control));
        } else {
            active.put(new Key(serial, control), index);
        }
    }

    /** Moves {@code delta} banks along, wrapping around {@code count} banks; returns the new index. */
    public int step(String serial, int control, int count, int delta) {
        if (count <= 0) {
            return 0;
        }
        var current = Math.clamp(activeIndex(serial, control), 0, count - 1);
        var next = Math.floorMod(current + delta, count);
        setActive(serial, control, next);
        return next;
    }
}
