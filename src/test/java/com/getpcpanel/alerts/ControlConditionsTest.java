package com.getpcpanel.alerts;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.getpcpanel.device.provider.pcpanel.DeviceType;
import com.getpcpanel.profile.DeviceSave;
import com.getpcpanel.profile.Profile;
import com.getpcpanel.profile.dto.LightingConfig.LightingMode;
import com.getpcpanel.profile.dto.NotificationAlert;
import com.getpcpanel.profile.dto.NotificationAlert.AlertTrigger;
import com.getpcpanel.profile.dto.SingleKnobLightingConfig.SINGLE_KNOB_MODE;

class ControlConditionsTest {
    private static final String KNOB = "knob:0";
    private final DeviceSave device = new DeviceSave();
    private Profile profile;
    private Profile base;

    @BeforeEach
    void setUp() {
        device.setNotifications(Map.of());
        profile = custom("own");
        base = custom("base");
        profile.getLightingConfig().knobConfigs()[0].setMode(SINGLE_KNOB_MODE.STATIC);
    }

    private static Profile custom(String name) {
        var result = new Profile(name, DeviceType.PCPANEL_PRO);
        result.getLightingConfig().setLightingMode(LightingMode.CUSTOM);
        return result;
    }

    private static NotificationAlert condition(String expression) {
        return NotificationAlert.builder().trigger(AlertTrigger.CONDITION).condition(expression).id(expression).build();
    }

    private static NotificationAlert notification(String app) {
        return NotificationAlert.builder().trigger(AlertTrigger.TASKBAR_FLASH).app(app).id(app).build();
    }

    private static NotificationAlert muted(String id, boolean off) {
        return NotificationAlert.muted("#111111", null, off, id);
    }

    private List<String> ids(String control) {
        return ControlConditions.of("pro", device, profile, base, control).stream().map(NotificationAlert::id).toList();
    }

    @Test
    void aControlNobodyTouchedHasIsMuted() {
        assertEquals(List.of("muted|pro|knob:0"), ids(KNOB));
        assertEquals(List.of(), ids("logo"), "no action belongs to the logo");
    }

    @Test
    void everyProfileComesFirstAndIsMutedLastUnlessPutElsewhere() {
        device.setNotifications(Map.of(KNOB, List.of(notification("discord"))));
        profile.setNotifications(Map.of(KNOB, List.of(condition("a"))));
        assertEquals(List.of("discord", "a", "muted|pro|knob:0"), ids(KNOB));

        profile.setNotifications(Map.of(KNOB, List.of(muted("m", false), condition("a"))));
        assertEquals(List.of("discord", "m", "a"), ids(KNOB));
    }

    @Test
    void whilePanelsShowOneLightingOnlyNotificationsCount() {
        profile.getLightingConfig().setLightingMode(LightingMode.ALL_RAINBOW);
        profile.setNotifications(Map.of(KNOB, List.of(condition("a"), notification("teams"), muted("m", false))));
        assertEquals(List.of("teams"), ids(KNOB));
    }

    @Test
    void aControlAsInTheBaseLayerTakesItsConditionsButNotItsNotifications() {
        base.setNotifications(Map.of(KNOB, List.of(notification("base app"), condition("b"), muted("bm", false))));
        assertEquals(List.of("muted|pro|knob:0"), ids(KNOB), "it has a color of its own");

        profile.getLightingConfig().knobConfigs()[0].setMode(SINGLE_KNOB_MODE.NONE);
        assertEquals(List.of("b", "bm"), ids(KNOB));

        profile.setNotifications(Map.of(KNOB, List.of(muted("m", true))));
        assertEquals(List.of("m", "b"), ids(KNOB), "its own Is muted takes the place of the base layer's");
    }

    @Test
    void aLightFollowsItsActionUnlessThatLineIsOff() {
        assertTrue(ControlConditions.followsAction(profile, base, 3));
        base.setNotifications(Map.of("control:3", List.of(muted("bm", true))));
        assertFalse(ControlConditions.followsAction(profile, base, 3));
        profile.setNotifications(Map.of("control:3", List.of(muted("m", false))));
        assertTrue(ControlConditions.followsAction(profile, base, 3));
    }
}
