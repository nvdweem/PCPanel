package com.getpcpanel.integration.volume.mutecolor;

import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;

import org.apache.commons.lang3.StringUtils;

import com.getpcpanel.alerts.AlertService;
import com.getpcpanel.commands.Commands;
import com.getpcpanel.integration.volume.platform.AudioDeviceEvent;
import com.getpcpanel.integration.volume.platform.AudioSessionEvent;
import com.getpcpanel.device.Device;
import com.getpcpanel.integration.discord.DiscordChangedEvent;
import com.getpcpanel.device.DeviceHolder;
import com.getpcpanel.integration.obs.OBSConnectEvent;
import com.getpcpanel.integration.obs.OBSMuteEvent;
import com.getpcpanel.profile.BaseLayerService;
import com.getpcpanel.profile.LightingChangedToDefaultEvent;
import com.getpcpanel.profile.Profile;
import com.getpcpanel.profile.BankChangedEvent;
import com.getpcpanel.profile.ProfileSwitchedEvent;
import com.getpcpanel.profile.SaveService;
import com.getpcpanel.profile.WindowFocusChangedEvent;
import com.getpcpanel.profile.dto.LightingConfig;
import com.getpcpanel.profile.dto.LightingConfig.LightingMode;
import com.getpcpanel.profile.dto.SingleSliderLabelLightingConfig;
import com.getpcpanel.profile.dto.SingleSliderLabelLightingConfig.SINGLE_SLIDER_LABEL_MODE;
import com.getpcpanel.rest.EventBroadcaster.LightingChangedEvent;
import com.getpcpanel.rest.EventBroadcaster.VisualColorsChangedEvent;
import com.getpcpanel.util.coloroverride.ColorOverrideHolder;
import com.getpcpanel.util.coloroverride.IOverrideColorProvider;
import com.getpcpanel.util.coloroverride.IOverrideColorProviderProvider;
import com.getpcpanel.integration.sonar.SonarChangedEvent;
import com.getpcpanel.integration.wavelink.WaveLinkChangedEvent;

import jakarta.annotation.Priority;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Event;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Inject;
import lombok.extern.log4j.Log4j2;

/**
 * Tells {@link AlertService} when what is muted may have changed, so the "Is muted" lines of the controls follow at once.
 * The color of a slider's label that doesn't follow its slider but has a muted color of its own is set here.
 */
@Log4j2
@Priority(0)
@ApplicationScoped
class MuteColorService implements IOverrideColorProviderProvider {
    @Inject
    DeviceHolder devices;
    @Inject
    SaveService saveService;
    @Inject
    BaseLayerService baseLayer;
    @Inject
    MuteStates mutes;
    @Inject
    AlertService alerts;
    @Inject
    Event<VisualColorsChangedEvent> visualColorsChanged;

    private final ColorOverrideHolder holder = new ColorOverrideHolder();

    // ── recompute triggers ──────────────────────────────────────────────────────
    public void onDeviceConnected(@Observes DeviceHolder.DeviceFullyConnectedEvent event) {
        recomputeAll();
    }

    public void onLightingChangedToDefault(@Observes LightingChangedToDefaultEvent event) {
        recomputeAll();
    }

    public void onProfileSwitched(@Observes ProfileSwitchedEvent event) {
        recomputeAll();
    }

    public void onBankChanged(@Observes BankChangedEvent event) {
        recomputeAll();
    }

    public void onLightingChanged(@Observes LightingChangedEvent event) {
        // The user edited lighting (incl. the muted color or the follow target) — re-evaluate so a
        // changed muted color previews immediately even while the target is already muted.
        recomputeAll();
    }

    public void onAudioSession(@Observes AudioSessionEvent event) {
        recomputeAll();
    }

    public void onAudioDevice(@Observes AudioDeviceEvent event) {
        recomputeAll();
    }

    public void onObsMute(@Observes OBSMuteEvent event) {
        recomputeAll();
    }

    public void onObsConnect(@Observes OBSConnectEvent event) {
        recomputeAll();
    }

    public void onWaveLink(@Observes WaveLinkChangedEvent event) {
        recomputeAll();
    }

    public void onDiscord(@Observes DiscordChangedEvent event) {
        recomputeAll();
    }

    public void onSonar(@Observes SonarChangedEvent event) {
        recomputeAll();
    }

    public void onWindowFocusChanged(@Observes WindowFocusChangedEvent event) {
        // A focused-app control acts on a moving target, so its muted color has to be re-evaluated
        // against the application that now has focus.
        recomputeAll();
    }

    public void onDirty(@Observes MuteOverridesDirtyEvent event) {
        recomputeAll();
    }

    /**
     * What is muted may have changed: the "Is muted" lines are looked at again, and the slider labels with a muted color
     * of their own.
     */
    public synchronized void recomputeAll() {
        alerts.statesChanged();
        for (var serial : saveService.get().getDevices().keySet()) {
            devices.getDevice(serial).ifPresent(device -> recomputeDevice(serial, device));
        }
    }

    private void recomputeDevice(String serial, Device device) {
        LightingConfig lc;
        Profile profile;
        try {
            lc = device.lightingConfig();
            profile = device.currentProfile();
        } catch (Exception e) {
            log.debug("Skipping mute-override recompute for {}", serial, e);
            return;
        }
        // overrides are only consulted in CUSTOM mode; stale ones are never read and are corrected on the next recompute
        if (lc == null || lc.lightingMode() != LightingMode.CUSTOM) {
            return;
        }
        if (applyOverrides(serial, baseLayer.effectiveLighting(serial, lc), () -> mutes.followed(serial, profile))) {
            try {
                device.setLighting(lc, true);
            } catch (Exception e) {
                log.error("Unable to re-send mute-override lighting for {}", serial, e);
            }
            visualColorsChanged.fire(new VisualColorsChangedEvent(serial));
        }
    }

    /** Sets or clears the muted color of every label that has one; returns whether any changed. */
    boolean applyOverrides(String serial, LightingConfig lc, Supplier<Map<Integer, Commands>> followed) {
        var labels = lc.sliderLabelConfigs();
        var changed = false;
        Map<Integer, Commands> actions = null;
        for (var i = 0; i < labels.length; i++) {
            var color = labels[i].getMuteOverrideColor();
            var muted = false;
            // a label that follows its slider gets the slider's color, muted or not
            if (StringUtils.isNotBlank(color) && !labels[i].follows(lc.sliderConfigs()[i])) {
                actions = actions == null ? followed.get() : actions;
                muted = mutes.muted(actions.get(lc.knobConfigs().length + i), labels[i].getMuteOverrideDeviceOrFollow());
            }
            var shown = holder.getSliderLabelOverride(serial, i).map(SingleSliderLabelLightingConfig::getColor).orElse(null);
            if (Objects.equals(shown, muted ? color : null)) {
                continue;
            }
            holder.setSliderLabelOverride(serial, i, muted ? new SingleSliderLabelLightingConfig().setMode(SINGLE_SLIDER_LABEL_MODE.STATIC).setColor(color) : null);
            changed = true;
        }
        return changed;
    }

    @Override
    public IOverrideColorProvider getOverrideColorProvider() {
        return holder;
    }
}
