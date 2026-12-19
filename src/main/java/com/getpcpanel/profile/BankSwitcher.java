package com.getpcpanel.profile;

import javax.annotation.Nullable;

import org.apache.commons.lang3.StringUtils;

import com.getpcpanel.device.Device;
import com.getpcpanel.device.DeviceHolder;

import io.quarkus.arc.Unremovable;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Event;
import jakarta.inject.Inject;
import one.util.streamex.IntStreamEx;

/**
 * Switches the bank a control runs. A target is {@link #NEXT}, {@link #PREVIOUS}, {@link #FIRST} (the control's own
 * actions) or a bank's id. Nothing is saved and no action runs; {@link BankChangedEvent} tells what follows the control.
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

    /** Switches the control's bank; returns the name of the bank it runs now, or null when it has no banks. */
    @Nullable
    public String select(String serial, int control, @Nullable String target) {
        var profile = devices.getDevice(serial).map(Device::currentProfile).orElse(null);
        if (profile == null) {
            return null;
        }
        var controlBanks = baseLayer.controlBanks(serial, profile, control);
        if (controlBanks == null) {
            return null;
        }
        var count = controlBanks.getBanks().size() + 1;
        banks.setActive(serial, control, baseLayer.activeBank(serial, profile, control)); // past the banks: the first
        var index = switch (StringUtils.defaultIfBlank(target, FIRST)) {
            case NEXT -> banks.step(serial, control, count, 1);
            case PREVIOUS -> banks.step(serial, control, count, -1);
            case FIRST -> 0;
            default -> IntStreamEx.range(controlBanks.getBanks().size())
                                  .findFirst(i -> StringUtils.equals(controlBanks.getBanks().get(i).getId(), target))
                                  .orElse(-1) + 1;
        };
        banks.setActive(serial, control, index);
        eventBus.fire(new BankChangedEvent(serial, control, index));
        return baseLayer.activeBankName(serial, profile, control);
    }

    /**
     * The control "this control" means for an action on {@code own}: itself when it has banks, else the device's one
     * control with banks (a standalone button switching its strip's fader), else itself.
     */
    public int ownControl(String serial, int own) {
        var profile = devices.getDevice(serial).map(Device::currentProfile).orElse(null);
        if (profile == null || baseLayer.controlBanks(serial, profile, own) != null) {
            return own;
        }
        var banked = baseLayer.bankedControls(serial, profile);
        return banked.size() == 1 ? banked.first() : own;
    }

    /** Whether the control runs bank {@code target}; null for a step or a control without banks. */
    @Nullable
    public Boolean isActive(String serial, int control, @Nullable String target) {
        if (NEXT.equals(target) || PREVIOUS.equals(target)) {
            return null;
        }
        var profile = devices.getDevice(serial).map(Device::currentProfile).orElse(null);
        var controlBanks = profile == null ? null : baseLayer.controlBanks(serial, profile, control);
        if (controlBanks == null) {
            return null;
        }
        var index = baseLayer.activeBank(serial, profile, control);
        if (StringUtils.isBlank(target) || FIRST.equals(target)) {
            return index == 0;
        }
        return index > 0 && StringUtils.equals(controlBanks.getBanks().get(index - 1).getId(), target);
    }
}
