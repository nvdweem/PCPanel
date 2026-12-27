package com.getpcpanel.integration.volume.mutecolor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

import com.getpcpanel.commands.Commands;
import com.getpcpanel.commands.CommandsType;
import com.getpcpanel.commands.command.Command;
import com.getpcpanel.integration.sonar.SonarChangedEvent;
import com.getpcpanel.profile.dto.LightingConfig;
import com.getpcpanel.profile.dto.LightingConfig.LightingMode;
import com.getpcpanel.integration.wavelink.command.CommandWaveLinkChangeLevel;
import com.getpcpanel.integration.wavelink.command.WaveLinkCommandTarget;

/**
 * Exercises the mute-override mapping for the exact reported scenario: a Pro slider bound to a Wave
 * Link channel volume, with a muted color, should get a STATIC override of that color when the
 * channel is muted (and lose it when unmuted). Uses a stub resolver so the orchestration — slider
 * indexing, blank-target → FOLLOW, override apply/clear — is what's under test.
 */
class MuteColorServiceTest {
    private static MuteColorService service() {
        var service = new MuteColorService();
        service.mutes = new MuteStates();
        return service;
    }

    private static Commands waveLinkChannelVolume(String channelId) {
        Command cmd = new CommandWaveLinkChangeLevel(WaveLinkCommandTarget.Channel, channelId, null, null);
        return new Commands(List.of(cmd), CommandsType.allAtOnce);
    }

    private static MuteColorService serviceWithMuteState(boolean muted) {
        var service = service();
        service.mutes.resolvers = List.of((command, target) -> Optional.of(muted));
        return service;
    }

    private static LightingConfig proCustomWithSliderMuteColor(String color) {
        var lc = new LightingConfig(5, 4); // Pro: knobs at analog index 0-4, sliders at 5-8
        lc.setLightingMode(LightingMode.CUSTOM);
        lc.sliderLabelConfigs()[0].setMuteOverrideColor(color);
        lc.sliderLabelConfigs()[0].setFollowSlider(false);
        return lc;
    }

    @Test
    void mutedWaveLinkSliderGetsOverrideColor() {
        var service = serviceWithMuteState(true);
        var lc = proCustomWithSliderMuteColor("#FF0000");
        var dialData = Map.of(5, waveLinkChannelVolume("music")); // slider 0 == analog index 5

        var changed = service.applyOverrides("serial", lc, () -> dialData);

        assertTrue(changed, "muting should apply an override");
        var override = service.getOverrideColorProvider().getSliderLabelOverride("serial", 0);
        assertTrue(override.isPresent(), "slider 0 should have a mute override");
        assertEquals("#FF0000", override.get().getColor());
    }

    @Test
    void unmutedWaveLinkSliderHasNoOverride() {
        var service = serviceWithMuteState(false);
        var lc = proCustomWithSliderMuteColor("#FF0000");
        var dialData = Map.of(5, waveLinkChannelVolume("music"));

        var changed = service.applyOverrides("serial", lc, () -> dialData);

        assertFalse(changed, "an unmuted channel should not apply an override");
        assertTrue(service.getOverrideColorProvider().getSliderLabelOverride("serial", 0).isEmpty());
    }

    @Test
    void blackIsAUsableMuteColourNotTreatedAsOff() {
        var service = serviceWithMuteState(true);
        var lc = proCustomWithSliderMuteColor("#000000");
        var dialData = Map.of(5, waveLinkChannelVolume("music"));

        var changed = service.applyOverrides("serial", lc, () -> dialData);

        assertTrue(changed, "black is an explicit color, not the off state");
        var override = service.getOverrideColorProvider().getSliderLabelOverride("serial", 0);
        assertTrue(override.isPresent(), "a muted channel with a black mute color gets a (black) override");
        assertEquals("#000000", override.get().getColor());
    }

    @Test
    void unmutingClearsAPreviouslyAppliedOverride() {
        var service = service();
        var lc = proCustomWithSliderMuteColor("#FF0000");
        var dialData = Map.of(5, waveLinkChannelVolume("music"));

        service.mutes.resolvers = List.of((command, target) -> Optional.of(true));
        service.applyOverrides("serial", lc, () -> dialData);
        assertTrue(service.getOverrideColorProvider().getSliderLabelOverride("serial", 0).isPresent());

        service.mutes.resolvers = List.of((command, target) -> Optional.of(false));
        var changed = service.applyOverrides("serial", lc, () -> dialData);

        assertTrue(changed, "unmuting should clear the override");
        assertTrue(service.getOverrideColorProvider().getSliderLabelOverride("serial", 0).isEmpty());
    }

    /** Like the real resolvers, which claim a control only when the target is {@link MuteStateResolver#FOLLOW}. */
    private static MuteColorService serviceFollowingOnly(boolean muted) {
        var service = service();
        service.mutes.resolvers = List.of((command, target) -> MuteStateResolver.FOLLOW.equals(target) ? Optional.of(muted) : Optional.empty());
        return service;
    }

    @Test
    void aBlankTargetFollowsTheControlsOwnCommand() {
        var service = serviceFollowingOnly(true);
        var lc = proCustomWithSliderMuteColor("#FF0000");

        var changed = service.applyOverrides("serial", lc, () -> Map.of(5, waveLinkChannelVolume("music")));

        assertTrue(changed, "a blank target means follow whatever the control drives");
        assertTrue(service.getOverrideColorProvider().getSliderLabelOverride("serial", 0).isPresent());
    }

    @Test
    void theLegacyFollowTargetAlsoMeansFollow() {
        var service = serviceFollowingOnly(true);
        var lc = proCustomWithSliderMuteColor("#FF0000");
        // The wording save files written by the pre-Angular lighting dialog carry for "follow this control".
        lc.sliderLabelConfigs()[0].setMuteOverrideDeviceOrFollow("Follow what is controlled by this knob/slider");

        var changed = service.applyOverrides("serial", lc, () -> Map.of(5, waveLinkChannelVolume("music")));

        assertTrue(changed, "the legacy follow wording must resolve like a blank target");
        assertTrue(service.getOverrideColorProvider().getSliderLabelOverride("serial", 0).isPresent());
    }

    @Test
    void sonarStateChangeTriggersARecompute() {
        var recomputed = new AtomicInteger();
        var service = new MuteColorService() {
            @Override public synchronized void recomputeAll() {
                recomputed.incrementAndGet();
            }
        };

        service.onSonar(new SonarChangedEvent());

        assertEquals(1, recomputed.get());
    }

    @Test
    void aFixedTargetWorksOnAControlWithoutAnAction() {
        var service = service();
        service.mutes.resolvers = List.of((command, target) -> "Yeti".equals(target) ? Optional.of(true) : Optional.empty());
        var lc = new LightingConfig(5, 4);
        lc.setLightingMode(LightingMode.CUSTOM);
        lc.sliderLabelConfigs()[1].setMuteOverrideColor("#00FF00");
        lc.sliderLabelConfigs()[1].setMuteOverrideDeviceOrFollow("Yeti");

        assertTrue(service.applyOverrides("serial", lc, () -> Map.of()));
        assertEquals("#00FF00", service.getOverrideColorProvider().getSliderLabelOverride("serial", 1).orElseThrow().getColor());

        lc.sliderLabelConfigs()[1].setFollowSlider(true);
        assertTrue(service.applyOverrides("serial", lc, Map::of), "a label that follows its slider has no muted color of its own");
        assertTrue(service.getOverrideColorProvider().getSliderLabelOverride("serial", 1).isEmpty());
    }
}
