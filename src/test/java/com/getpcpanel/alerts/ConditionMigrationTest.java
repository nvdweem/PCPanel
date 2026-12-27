package com.getpcpanel.alerts;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.getpcpanel.device.provider.pcpanel.DeviceType;
import com.getpcpanel.profile.Profile;
import com.getpcpanel.profile.dto.NotificationAlert;
import com.getpcpanel.profile.dto.NotificationAlert.AlertEffect;
import com.getpcpanel.profile.dto.NotificationAlert.AlertTrigger;
import com.getpcpanel.profile.dto.OutputSetting;
import com.getpcpanel.profile.dto.SingleKnobLightingConfig.SINGLE_KNOB_MODE;

class ConditionMigrationTest {
    private Profile profile;

    @BeforeEach
    void setUp() {
        profile = new Profile("p", DeviceType.PCPANEL_PRO);
        profile.setConditionsMoved(false);
    }

    private NotificationAlert only(String control) {
        var lines = profile.notificationsOf(control);
        assertEquals(1, lines.size(), () -> control + ": " + lines);
        return lines.getFirst();
    }

    @Test
    void aMutedColorBecomesItsLineAndAControlWithoutOneKeepsItsColor() {
        var knobs = profile.getLightingConfig().knobConfigs();
        knobs[0].setMuteOverrideColor("#00ff00");
        knobs[1].setMuteOverrideColor("#0000ff");
        knobs[1].setMuteOverrideDeviceOrFollow("Yeti");

        assertTrue(ConditionMigration.move(profile, true));

        assertEquals("#00ff00", only("knob:0").color());
        assertFalse(only("knob:0").disabled());
        assertNull(only("knob:0").source());
        assertEquals("Yeti", only("knob:1").source());
        assertTrue(only("knob:2").disabled(), "it had no muted color, so muting still changes nothing");
        assertNull(knobs[0].getMuteOverrideColor());
        assertFalse(ConditionMigration.move(profile, true), "once");
    }

    @Test
    void aControlTheBaseLayerColorsKeepsFollowingIt() {
        profile.getLightingConfig().knobConfigs()[0].setMode(SINGLE_KNOB_MODE.NONE);
        profile.getLightingConfig().knobConfigs()[1].setMode(SINGLE_KNOB_MODE.STATIC);
        ConditionMigration.move(profile, false);
        assertEquals(List.of(), profile.notificationsOf("knob:0"));
        assertEquals(AlertTrigger.MUTED, only("knob:1").trigger());
    }

    @Test
    void aLightsTemplateBecomesConditionsInPlaceOfItsAction() {
        profile.getOutputData().put(4, new OutputSetting(null, "{{#if muted}}blink{{#else}}on{{/if}}"));
        ConditionMigration.move(profile, true);

        var lines = profile.notificationsOf("control:4");
        assertEquals(List.of(AlertTrigger.CONDITION, AlertTrigger.MUTED), lines.stream().map(NotificationAlert::trigger).toList());
        assertEquals("muted", lines.getFirst().condition());
        assertEquals(AlertEffect.BLINK, lines.getFirst().effect());
        assertTrue(lines.getLast().disabled());
        assertEquals("on", profile.getOutputData().get(4).getCondition());
    }

    @Test
    void anAgentsMutedColorGoesToTheLine() {
        profile.setConditionsMoved(true);
        var lighting = profile.getLightingConfig();
        for (var knob : lighting.knobConfigs()) {
            knob.setMuteOverrideColor(NotificationAlert.MUTED_COLOR);
        }
        for (var slider : lighting.sliderConfigs()) {
            slider.setMuteOverrideColor(NotificationAlert.MUTED_COLOR);
        }
        lighting.knobConfigs()[2].setMuteOverrideColor("#123456");
        ConditionMigration.takeMuted(profile, lighting);
        assertEquals(java.util.Set.of("knob:2"), profile.getNotifications().keySet(), "the others are as they are by themselves");
        assertEquals("#123456", only("knob:2").color());
    }
}
