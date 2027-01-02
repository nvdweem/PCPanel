package com.getpcpanel.integration.volume.level;

import java.util.Collection;
import java.util.List;
import java.util.function.Predicate;

import javax.annotation.Nullable;

import org.apache.commons.lang3.StringUtils;

import com.getpcpanel.commands.Commands;
import com.getpcpanel.integration.volume.EverythingElse;
import com.getpcpanel.integration.volume.command.CommandVolumeDevice;
import com.getpcpanel.integration.volume.command.CommandVolumeFocus;
import com.getpcpanel.integration.volume.command.CommandVolumeProcess;
import com.getpcpanel.integration.volume.platform.AudioLevelMeter;
import com.getpcpanel.integration.volume.platform.AudioSession;
import com.getpcpanel.integration.volume.platform.ISndCtrl;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import one.util.streamex.StreamEx;

/**
 * How loud something plays, for the audio-level lights and the meters. A source is an audio-device name, {@code app:<exe>},
 * {@code defaultOutput} or {@code defaultInput} for the default speakers or microphone, or blank to follow what dial actions drive (the apps of an App-volume action, the device of a Device-volume action, the
 * focused app of a focus dial), else the default output.
 */
@ApplicationScoped
public class AudioLevelSources {
    /** Quietest level shown, in dB below full scale; louder maps linearly up to 0 dB. */
    static final float FLOOR_DB = 60;
    /** A source naming an app rather than an audio device. */
    static final String APP_PREFIX = "app:";
    /** The default output, whatever the control drives; the default microphone is {@link ISndCtrl#DEFAULT_INPUT}. */
    static final String DEFAULT_OUTPUT = "defaultOutput";

    @Inject ISndCtrl sndCtrl;

    /** The linear peak of {@code source}, or of what {@code commands} drive when it is blank. */
    public float peak(Commands commands, @Nullable String source, AudioLevelMeter.Levels levels, Collection<AudioSession> sessions) {
        var named = StringUtils.trimToEmpty(source);
        if (named.startsWith(APP_PREFIX)) {
            var app = named.substring(APP_PREFIX.length());
            if (levels.apps() != null) {
                return levels.apps().named(List.of(app));
            }
            return sessionPeak(levels, sessions, s -> s.matches(app));
        }
        if (DEFAULT_OUTPUT.equals(named)) {
            return levels.defaultOutput();
        }
        if (ISndCtrl.DEFAULT_INPUT.equals(named)) {
            var input = sndCtrl.defaultDeviceOnEmpty(ISndCtrl.DEFAULT_INPUT);
            return StringUtils.isBlank(input) ? 0f : levels.device(input);
        }
        if (!named.isEmpty()) {
            // An exact name wins: Wave Link names virtual devices after what they carry, so names contain each other.
            var devices = sndCtrl.devices();
            var exact = StreamEx.of(devices).filter(d -> StringUtils.equalsIgnoreCase(d.name(), named)).toList();
            return StreamEx.of(exact.isEmpty() ? StreamEx.of(devices).filter(d -> StringUtils.containsIgnoreCase(d.name(), named)).toList() : exact)
                           .map(d -> levels.device(d.id()))
                           .max(Float::compare).orElse(0f);
        }
        for (var cmd : commands.getCommands()) {
            if (cmd instanceof CommandVolumeProcess p && p.getProcessName() != null) {
                // An app group is metered as every app: a light has no notion of which apps another control claims.
                var names = p.getProcessName().stream().anyMatch(EverythingElse::isToken) ? null : p.getProcessName();
                if (levels.apps() != null) {
                    return names == null ? levels.defaultOutput() : levels.apps().named(names);
                }
                return sessionPeak(levels, sessions, s -> names == null ? !s.isSystemSounds() : names.stream().anyMatch(s::matches));
            }
            if (cmd instanceof CommandVolumeDevice d) {
                if (StringUtils.isBlank(d.getDeviceId())) {
                    return levels.defaultOutput();
                }
                var device = sndCtrl.defaultDeviceOnEmpty(d.getDeviceId());
                return device == null ? 0f : levels.device(device);
            }
            if (cmd instanceof CommandVolumeFocus) {
                if (levels.apps() != null) {
                    return levels.apps().focused();
                }
                var focus = sndCtrl.getFocusApplication();
                return StringUtils.isBlank(focus) ? 0f
                        : sessionPeak(levels, sessions, s -> s.executable() != null && StringUtils.equalsIgnoreCase(s.executable().getPath(), focus) || s.matches(focus));
            }
        }
        return levels.defaultOutput();
    }

    /** The sessions to meter, read once per sample. */
    public Collection<AudioSession> sessions() {
        return sndCtrl.getAllSessions();
    }

    private static float sessionPeak(AudioLevelMeter.Levels levels, Collection<AudioSession> sessions, Predicate<AudioSession> which) {
        return StreamEx.of(sessions).filter(which).map(levels::session).max(Float::compare).orElse(0f);
    }

    /** A linear peak as 0..1 on a dB scale from {@link #FLOOR_DB} below full scale up to full scale. */
    public static float shape(float peak) {
        if (peak <= 0) {
            return 0;
        }
        var db = 20 * (float) Math.log10(peak);
        return Math.max(0, Math.min(1, (db + FLOOR_DB) / FLOOR_DB));
    }
}
