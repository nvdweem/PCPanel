package com.getpcpanel.alerts;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.UUID;

import javax.annotation.Nullable;

import org.apache.commons.lang3.StringUtils;

import com.getpcpanel.device.descriptor.DeviceDescriptor;
import com.getpcpanel.device.descriptor.LightGroupKind;
import com.getpcpanel.device.lightshow.LightShow.Layout;
import com.getpcpanel.device.provider.pcpanel.DescriptorFactory;
import com.getpcpanel.profile.DeviceSave;
import com.getpcpanel.profile.Save;
import com.getpcpanel.profile.dto.NotificationAlert;

/**
 * Moves the notification lights of the settings ({@code Save.notificationAlerts}, one list for every device) to the
 * controls they light: each goes, in the same order, to the notifications for every profile of the knob, slider or logo
 * it named, on each PCPanel that has that light. A device is done once; one whose lights are not known yet (saved before
 * devices kept their descriptor) is done when it connects.
 */
public final class NotificationMigration {
    private NotificationMigration() {
    }

    /** Moves the old lights to every device whose lights are known; returns whether anything changed. */
    public static boolean moveLegacy(Save save) {
        var changed = false;
        for (var deviceSave : save.getDevices().values()) {
            var descriptor = deviceSave.getCapabilities();
            if (descriptor != null) {
                changed |= moveLegacy(save, deviceSave, descriptor);
            }
        }
        return changed;
    }

    /**
     * Moves the old lights to {@code deviceSave}, whose lights {@code descriptor} describes; returns whether there were any
     * to move (a device marked done without them needs no rewrite of the file: the next save marks it).
     */
    public static boolean moveLegacy(Save save, DeviceSave deviceSave, DeviceDescriptor descriptor) {
        if (deviceSave.isLegacyAlertsMoved()) {
            return false;
        }
        deviceSave.setLegacyAlertsMoved(true);
        if (save.getNotificationAlerts().isEmpty() || !DescriptorFactory.PROVIDER_ID.equals(descriptor.providerId())) {
            return false; // only a PCPanel had these lights
        }
        var notifications = deviceSave.getNotifications() == null ? new HashMap<String, List<NotificationAlert>>() : new HashMap<>(deviceSave.getNotifications());
        for (var alert : save.getNotificationAlerts()) {
            var control = StringUtils.strip(alert.target());
            if (!hasLight(descriptor, control)) {
                continue;
            }
            var list = new ArrayList<>(notifications.getOrDefault(control, List.of()));
            list.add(alert.withTarget(null).withId(UUID.randomUUID().toString()));
            notifications.put(control, List.copyOf(list));
        }
        deviceSave.setNotifications(notifications);
        return true;
    }

    /** Whether a PCPanel described by {@code descriptor} has the light {@code control} names. */
    static boolean hasLight(DeviceDescriptor descriptor, @Nullable String control) {
        if (control == null) {
            return false;
        }
        if ("logo".equals(control)) {
            return descriptor.lightOutputs().stream().anyMatch(l -> l.group() == LightGroupKind.LOGO);
        }
        var layout = Layout.of(descriptor);
        return index(control, "knob:", layout.knobs()) || index(control, "slider:", layout.sliders());
    }

    private static boolean index(String control, String prefix, int count) {
        if (!control.startsWith(prefix)) {
            return false;
        }
        try {
            var i = Integer.parseInt(control.substring(prefix.length()));
            return i >= 0 && i < count;
        } catch (NumberFormatException e) {
            return false;
        }
    }
}
