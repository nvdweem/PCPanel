package com.getpcpanel.alerts;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.getpcpanel.device.provider.pcpanel.DescriptorFactory;
import com.getpcpanel.device.provider.pcpanel.DeviceType;
import com.getpcpanel.profile.DeviceSave;
import com.getpcpanel.profile.Save;
import com.getpcpanel.profile.dto.NotificationAlert;
import com.getpcpanel.profile.dto.NotificationAlert.AlertTrigger;

class NotificationMigrationTest {
    private static final NotificationAlert WHATSAPP = new NotificationAlert(AlertTrigger.NOTIFICATION, "WhatsApp.Root.exe", "logo", "#00FF47", false, null);
    private static final NotificationAlert DISCORD = new NotificationAlert(AlertTrigger.TASKBAR_FLASH, "Discord.exe", "logo", "#8000FF", true, null);
    private static final NotificationAlert SLIDER = new NotificationAlert(AlertTrigger.TASKBAR_FLASH, "Teams.exe", "slider:3", "#0000FF", false, null);

    @Test
    void eachLightMovesToItsControlOnEveryDeviceThatHasIt() {
        var save = new Save();
        save.setNotificationAlerts(List.of(WHATSAPP, DISCORD, SLIDER));
        var pro = device(save, "pro", DeviceType.PCPANEL_PRO);
        var mini = device(save, "mini", DeviceType.PCPANEL_MINI);

        assertTrue(NotificationMigration.moveLegacy(save));

        var logo = pro.notificationsOf("logo");
        assertEquals(List.of("WhatsApp.Root.exe", "Discord.exe"), logo.stream().map(NotificationAlert::app).toList(), "in the same order");
        assertNull(logo.getFirst().target());
        assertNotNull(logo.getFirst().id());
        assertEquals(1, pro.notificationsOf("slider:3").size());
        assertTrue(mini.notificationsOf("slider:3").isEmpty(), "a Mini has no sliders");
        assertTrue(mini.notificationsOf("logo").isEmpty(), "nor a logo");
        assertTrue(pro.isLegacyAlertsMoved());
    }

    @Test
    void aDeviceIsDoneOnce() {
        var save = new Save();
        save.setNotificationAlerts(List.of(WHATSAPP));
        var pro = device(save, "pro", DeviceType.PCPANEL_PRO);
        NotificationMigration.moveLegacy(save);
        assertFalse(NotificationMigration.moveLegacy(save));
        assertEquals(1, pro.notificationsOf("logo").size());
    }

    @Test
    void aDeviceSavedSinceGetsNone() {
        var save = new Save();
        save.setNotificationAlerts(List.of(WHATSAPP));
        var fresh = new DeviceSave(save, DescriptorFactory.forType(DeviceType.PCPANEL_PRO));
        assertFalse(NotificationMigration.moveLegacy(save, fresh, DescriptorFactory.forType(DeviceType.PCPANEL_PRO)));
        assertTrue(fresh.notificationsOf("logo").isEmpty());
    }

    private static DeviceSave device(Save save, String serial, DeviceType type) {
        var deviceSave = new DeviceSave();
        deviceSave.setCapabilities(DescriptorFactory.forType(type));
        save.getDevices().put(serial, deviceSave);
        return deviceSave;
    }
}
