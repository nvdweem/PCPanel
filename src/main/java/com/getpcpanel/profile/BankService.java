package com.getpcpanel.profile;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import javax.annotation.Nullable;

import jakarta.enterprise.context.ApplicationScoped;

/**
 * The active bank of each profile, by device and profile name. Kept in memory only, so switching a bank never writes the
 * save; a profile keeps its active bank while another profile runs, and every run starts on the first bank.
 */
@ApplicationScoped
public class BankService {
    private record Key(String serial, String profile) {
    }

    private final Map<Key, String> active = new ConcurrentHashMap<>();

    /** The name of the profile's active bank, or null when none was chosen. */
    @Nullable
    public String active(String serial, String profile) {
        return active.get(new Key(serial, profile));
    }

    public void setActive(String serial, String profile, @Nullable String name) {
        if (name == null) {
            active.remove(new Key(serial, profile));
        } else {
            active.put(new Key(serial, profile), name);
        }
    }

    /** Keeps the profile on its bank when that bank is renamed. */
    public void renamed(String serial, String profile, String from, String to) {
        active.computeIfPresent(new Key(serial, profile), (k, v) -> v.equalsIgnoreCase(from) ? to : v);
    }
}
