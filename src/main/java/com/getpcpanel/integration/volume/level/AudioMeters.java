package com.getpcpanel.integration.volume.level;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import javax.annotation.Nullable;

import com.getpcpanel.commands.Commands;
import com.getpcpanel.device.Device;
import com.getpcpanel.device.DeviceHolder;
import com.getpcpanel.device.feedback.FeedbackOutputs;
import com.getpcpanel.device.provider.midi.MidiProvider;
import com.getpcpanel.integration.volume.platform.AudioLevelMeter;
import com.getpcpanel.integration.volume.platform.AudioSession;
import com.getpcpanel.profile.BaseLayerService;
import com.getpcpanel.profile.Profile;
import com.getpcpanel.alerts.AlertService;
import com.getpcpanel.profile.dto.NotificationAlert;
import com.getpcpanel.profile.dto.OutputSetting;
import com.getpcpanel.sleepdetection.PanelsDarkEvent;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;
import lombok.extern.log4j.Log4j2;

/**
 * The meters of the connected devices: each shows how loud its source plays (its output setting's {@code audioSource}),
 * by default what the control it follows drives. A meter set to show a value is left to {@code FeedbackService}. {@link AudioLevelLightService}'s thread calls {@link #show} with every
 * sample; a level rises at once and falls back by {@link AudioLevelLightService#DECAY} per sample. While the panels are
 * dark every meter shows nothing.
 */
@Log4j2
@ApplicationScoped
public class AudioMeters {
    @Inject Instance<MidiProvider> midi;
    @Inject DeviceHolder devices;
    @Inject BaseLayerService baseLayer;
    @Inject AudioLevelSources sources;
    @Inject Instance<AlertService> alerts;

    private final Map<String, Float> smoothed = new HashMap<>();
    private volatile boolean dark;
    @Nullable private Collection<AudioSession> sessions;

    void onPanelsDark(@Observes PanelsDarkEvent event) {
        dark = event.dark();
    }

    /** Whether a connected device has a meter to show a level on. */
    public boolean wanted() {
        return !dark && outputDevices().stream().anyMatch(out -> out.outputs().stream().anyMatch(o -> measured(out, o)));
    }

    /** Shows one sample on every meter. */
    public void show(AudioLevelMeter.Levels levels) {
        sessions = null;
        for (var out : outputDevices()) {
            for (var output : out.outputs()) {
                if (!measured(out, output)) {
                    continue;
                }
                try {
                    out.showMeter(output.index(), dark ? 0 : level(out, output.index(), levels));
                } catch (RuntimeException e) {
                    log.debug("Meter {} of {} failed", output.index(), out.serial(), e);
                }
            }
        }
    }

    /** Whether an output is a meter showing how loud something plays. */
    private boolean measured(FeedbackOutputs out, FeedbackOutputs.Output output) {
        if (output.kind() != FeedbackOutputs.Kind.meter) {
            return false;
        }
        var showing = showing(out.serial(), output.index());
        if (showing != null) {
            return showing.level() == null;
        }
        var setting = setting(out.serial(), output.index());
        return setting == null || !setting.isMeterValue();
    }

    private int level(FeedbackOutputs out, int index, AudioLevelMeter.Levels levels) {
        var serial = out.serial();
        var setting = setting(serial, index);
        var followed = out.followedIndex(index);
        var commands = followed < 0 ? Commands.EMPTY : dialActions(serial, followed);
        var showing = showing(serial, index);
        var source = showing != null ? showing.audioSource() : setting == null ? null : setting.getAudioSource();
        var peak = AudioLevelSources.shape(peak(commands, source, levels));
        var key = serial + '|' + index;
        var next = Math.max(peak, smoothed.getOrDefault(key, 0f) * AudioLevelLightService.DECAY);
        if (next < 1f / 255) {
            next = 0;
        }
        smoothed.put(key, next);
        return Math.round(next * 255);
    }

    /** The line of its list the meter shows now, when that says what to show. */
    @Nullable
    private NotificationAlert showing(String serial, int index) {
        if (alerts == null || !alerts.isResolvable()) {
            return null;
        }
        return alerts.get().showingOn(serial, index).map(AlertService.Showing::alert).filter(a -> a.level() != null || a.audioSource() != null).orElse(null);
    }

    protected float peak(Commands commands, @Nullable String source, AudioLevelMeter.Levels levels) {
        if (sessions == null) {
            sessions = sources.sessions();
        }
        return sources.peak(commands, source, levels, sessions);
    }

    protected List<FeedbackOutputs> outputDevices() {
        if (midi == null || !midi.isResolvable()) {
            return List.of();
        }
        var provider = midi.get();
        return provider.feedbackDevices().stream().flatMap(serial -> provider.feedbackOutputs(serial).stream()).toList();
    }

    /** The dial actions control {@code index} runs now: its active bank, with the base layer filling in. */
    protected Commands dialActions(String serial, int index) {
        return profileOf(serial).map(p -> baseLayer.effectiveDial(serial, p, index)).orElse(Commands.EMPTY);
    }

    @Nullable
    protected OutputSetting setting(String serial, int index) {
        var profile = profileOf(serial).orElse(null);
        if (profile == null) {
            return null;
        }
        var own = profile.getOutputData().get(index);
        if (own != null) {
            return own;
        }
        return baseLayer.baseLayer(serial).filter(b -> b != profile).map(b -> b.getOutputData().get(index)).orElse(null);
    }

    private Optional<Profile> profileOf(String serial) {
        return devices.getDevice(serial).map(Device::currentProfile);
    }
}
