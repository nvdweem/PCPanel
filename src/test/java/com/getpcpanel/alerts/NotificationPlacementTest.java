package com.getpcpanel.alerts;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.getpcpanel.profile.DeviceSave;
import com.getpcpanel.profile.Profile;
import com.getpcpanel.profile.Save;
import com.getpcpanel.device.provider.pcpanel.DeviceType;
import com.getpcpanel.profile.dto.NotificationAlert;
import com.getpcpanel.profile.dto.NotificationAlert.AlertTrigger;
import com.getpcpanel.profile.dto.NotificationShow;

class NotificationPlacementTest {
    private static NotificationAlert alert(String app) {
        return new NotificationAlert(AlertTrigger.TASKBAR_FLASH, app, null, "#FFFFFF", false, null).withId(app);
    }

    @Test
    void thoseOfEveryProfileComeAboveTheCurrentProfilesOwn() {
        var save = new Save();
        var deviceSave = new DeviceSave();
        var main = new Profile("Default", DeviceType.PCPANEL_PRO);
        main.setNotifications(Map.of("logo", List.of(alert("discord"))));
        var gaming = new Profile("Gaming", DeviceType.PCPANEL_PRO);
        gaming.setNotifications(Map.of("logo", List.of(alert("steam"))));
        deviceSave.getProfiles().addAll(List.of(main, gaming));
        deviceSave.setCurrentProfileName("Default");
        deviceSave.setNotifications(Map.of("logo", List.of(alert("whatsapp"), alert("teams"))));
        deviceSave.setNotificationShow(Map.of("logo", new NotificationShow(true, 3, false)));
        save.getDevices().put("pro", deviceSave);

        var placed = AlertService.placed(save);

        assertEquals(List.of("whatsapp", "teams", "discord"), placed.alerts().stream().filter(NotificationAlert::isNotification).map(NotificationAlert::app).toList(), "Gaming's own are not on Default");
        assertEquals(List.of("pro|logo"), placed.alerts().stream().filter(NotificationAlert::isNotification).map(NotificationAlert::target).distinct().toList());
        assertEquals(new NotificationShow(true, 3, false), placed.shows().get("pro|logo"));

        deviceSave.setCurrentProfileName("Gaming");
        assertEquals(List.of("whatsapp", "teams", "steam"), AlertService.placed(save).alerts().stream().filter(NotificationAlert::isNotification).map(NotificationAlert::app).toList());
    }
}
