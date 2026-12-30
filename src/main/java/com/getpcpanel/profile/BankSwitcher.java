package com.getpcpanel.profile;

import java.util.List;

import javax.annotation.Nullable;

import org.apache.commons.lang3.StringUtils;

import com.getpcpanel.device.Device;
import com.getpcpanel.device.DeviceHolder;

import io.quarkus.arc.Unremovable;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Event;
import jakarta.inject.Inject;

/**
 * Switches the active bank of the device's profile; every control that has that bank follows, the others run their first
 * bank. A target is {@link #NEXT}, {@link #PREVIOUS}, {@link #FIRST} or a bank's name. Nothing is saved and no action runs; {@link BankChangedEvent} tells what follows it.
 */
@Unremovable
@ApplicationScoped
public class BankSwitcher {
    public static final String NEXT = "next";
    public static final String PREVIOUS = "previous";
    public static final String FIRST = "first";

    @Inject DeviceHolder devices;
    @Inject BaseLayerService baseLayer;
    @Inject BankService banks;
    @Inject Event<Object> eventBus;

    /** Switches the profile's bank; returns the name of the bank it runs now, or null when it has no banks. */
    @Nullable
    public String select(String serial, @Nullable String target) {
        var profile = devices.getDevice(serial).map(Device::currentProfile).orElse(null);
        if (profile == null) {
            return null;
        }
        var order = baseLayer.bankOrder(serial, profile);
        if (order.isEmpty()) {
            return null;
        }
        var current = Math.max(0, indexOf(order, baseLayer.activeBankName(serial, profile)));
        var name = switch (StringUtils.defaultIfBlank(target, FIRST)) {
            case NEXT -> order.get(Math.floorMod(current + 1, order.size()));
            case PREVIOUS -> order.get(Math.floorMod(current - 1, order.size()));
            case FIRST -> order.getFirst();
            default -> named(serial, profile, order, target);
        };
        return name == null ? null : activate(serial, profile, name);
    }

    /** Switches the profile to the bank of exactly this name; false when it has none, or the device isn't connected. */
    public boolean selectNamed(String serial, String bank) {
        var profile = devices.getDevice(serial).map(Device::currentProfile).orElse(null);
        var name = profile == null ? null : named(serial, profile, baseLayer.bankOrder(serial, profile), bank);
        return name != null && activate(serial, profile, name) != null;
    }

    private String activate(String serial, Profile profile, String name) {
        banks.setActive(serial, profile.getName(), name);
        eventBus.fire(new BankChangedEvent(serial, profile.getName(), name));
        return name;
    }

    /** Whether the profile runs bank {@code target}; null for a step or a profile without banks. */
    @Nullable
    public Boolean isActive(String serial, @Nullable String target) {
        if (NEXT.equals(target) || PREVIOUS.equals(target)) {
            return null;
        }
        var profile = devices.getDevice(serial).map(Device::currentProfile).orElse(null);
        var order = profile == null ? List.<String>of() : baseLayer.bankOrder(serial, profile);
        if (order.isEmpty()) {
            return null;
        }
        var active = baseLayer.activeBankName(serial, profile);
        var name = StringUtils.isBlank(target) || FIRST.equals(target) ? order.getFirst() : named(serial, profile, order, target);
        return name != null && name.equalsIgnoreCase(active);
    }

    @Nullable
    private String named(String serial, Profile profile, List<String> order, String target) {
        var index = indexOf(order, target);
        return index >= 0 ? order.get(index) : null;
    }

    private static int indexOf(List<String> order, @Nullable String name) {
        for (var i = 0; name != null && i < order.size(); i++) {
            if (order.get(i).equalsIgnoreCase(name)) {
                return i;
            }
        }
        return -1;
    }
}
