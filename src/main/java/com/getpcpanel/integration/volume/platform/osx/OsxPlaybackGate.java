package com.getpcpanel.integration.volume.platform.osx;

import java.util.Collection;
import java.util.List;

import javax.annotation.Nullable;

import com.getpcpanel.integration.volume.platform.PlaybackGate;
import com.getpcpanel.integration.volume.platform.osx.CoreAudioWrapper.AudioProcess;
import com.getpcpanel.platform.MacBuild;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

/**
 * Plays = a process whose output runs and that PCPanel hasn't muted, which CoreAudio tells without recording. A player that
 * keeps its output running while paused counts as playing. An input has no level without recording it, so it counts as
 * having sound while it exists and isn't muted; the visualizer leaves one that stays silent alone for a while.
 */
@MacBuild
@ApplicationScoped
class OsxPlaybackGate implements PlaybackGate {
    @Inject OsxPlaying playing;
    @Inject SndCtrlOsx sndCtrl;

    @Override
    public Playing check() {
        var look = playing.look();
        return new Playing() {
            private List<AudioProcess> of(Collection<String> apps) {
                return apps.isEmpty() ? look.heard() : look.named(apps);
            }

            @Override
            public boolean any(Collection<String> apps) {
                return of(apps).stream().anyMatch(look::isHeard);
            }

            @Override
            public String device(Collection<String> apps) {
                return look.outputOf(of(apps));
            }

            @Override
            public boolean output(@Nullable String deviceId) {
                var id = deviceId == null ? sndCtrl.defaultPlayer() : deviceId;
                return id != null && sndCtrl.getDevice(id) instanceof OsxAudioDevice device && look.playsOn(device);
            }

            @Override
            public boolean input(@Nullable String deviceId) {
                var id = deviceId == null ? sndCtrl.defaultRecorder() : deviceId;
                var device = id == null ? null : sndCtrl.getDevice(id);
                return device != null && device.isInput() && !device.muted();
            }
        };
    }
}
