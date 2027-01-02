package com.getpcpanel.integration.volume.platform.osx;

import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

import javax.annotation.Nullable;

import org.apache.commons.lang3.StringUtils;

import com.getpcpanel.integration.volume.platform.osx.CoreAudioWrapper.AudioProcess;
import com.getpcpanel.integration.volume.platform.osx.OsxRecorder.Source;
import com.getpcpanel.platform.MacBuild;
import com.getpcpanel.platform.process.OsxProcessHelper;
import com.getpcpanel.platform.process.OsxProcessHelper.FrontmostApp;
import com.getpcpanel.platform.process.OsxProcessHelper.RunningApp;
import com.getpcpanel.util.concurrent.AskedReader;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import one.util.streamex.StreamEx;

/**
 * Which processes play, by app and by output. The running apps and the app in front come from {@code lsappinfo}, a process
 * per question, so they are read on threads of their own, only while something asks.
 */
@MacBuild
@ApplicationScoped
class OsxPlaying {
    private static final long APPS_EVERY_MS = 2_000;
    private static final long FRONT_EVERY_MS = 1_000;

    private final CoreAudioWrapper wrapper;
    private final SndCtrlOsx sndCtrl;
    private final OsxProcessTapService taps;
    private final AskedReader<List<RunningApp>> apps;
    private final AskedReader<Optional<FrontmostApp>> front;

    @Inject
    OsxPlaying(CoreAudioWrapper wrapper, SndCtrlOsx sndCtrl, OsxProcessTapService taps, OsxProcessHelper processHelper) {
        this(wrapper, sndCtrl, taps,
                new AskedReader<>("mac-audio-apps", APPS_EVERY_MS, List.of(), processHelper::listApps),
                new AskedReader<>("mac-front-app", FRONT_EVERY_MS, Optional.empty(), () -> Optional.ofNullable(processHelper.getFrontmostApp())));
    }

    OsxPlaying(CoreAudioWrapper wrapper, SndCtrlOsx sndCtrl, OsxProcessTapService taps, AskedReader<List<RunningApp>> apps, AskedReader<Optional<FrontmostApp>> front) {
        this.wrapper = wrapper;
        this.sndCtrl = sndCtrl;
        this.taps = taps;
        this.apps = apps;
        this.front = front;
    }

    /** One look at what plays. */
    Look look() {
        return new Look(wrapper.audioProcesses(), taps.replayed());
    }

    final class Look {
        private final List<AudioProcess> processes;
        private final Set<Integer> replayed;

        private Look(List<AudioProcess> processes, Set<Integer> replayed) {
            this.processes = processes;
            this.replayed = replayed;
        }

        /** The processes of the apps with these names, helpers included. */
        List<AudioProcess> named(Collection<String> names) {
            var running = apps.get();
            return of(StreamEx.of(names).flatCollection(name -> SndCtrlOsx.matchingApps(name, running)).toList());
        }

        List<AudioProcess> focused() {
            var app = front.get().orElse(null);
            return app == null ? List.of() : of(StreamEx.of(apps.get()).filter(a -> a.pid() == app.pid()).toList());
        }

        private List<AudioProcess> of(List<RunningApp> found) {
            var pids = new HashSet<Integer>();
            for (var app : found) {
                pids.add(app.pid());
                pids.addAll(app.coalitionPids());
            }
            return StreamEx.of(processes).filter(p -> pids.contains(p.pid())).toList();
        }

        /** Every process that plays and that PCPanel hasn't muted. */
        List<AudioProcess> heard() {
            return StreamEx.of(processes).filter(this::isHeard).toList();
        }

        boolean isHeard(AudioProcess process) {
            return process.playing() && !(replayed.contains(process.object()) && taps.isMuted(process.pid()));
        }

        /** What to record for these processes; null while none of them plays. */
        @Nullable
        Source source(List<AudioProcess> of) {
            return StreamEx.of(of).noneMatch(AudioProcess::playing) ? null : new Source.Processes(StreamEx.of(of).map(AudioProcess::object).toSet());
        }

        /** What to record for a device: an input as it is, an output while something plays on it. Null for the default output. */
        @Nullable
        Source source(@Nullable String deviceId) {
            var id = StringUtils.isBlank(deviceId) ? sndCtrl.defaultPlayer() : deviceId;
            if (id == null || !(sndCtrl.getDevice(id) instanceof OsxAudioDevice device)) {
                return null;
            }
            if (device.isInput()) {
                return new Source.Input(device.deviceId());
            }
            return playsOn(device) ? new Source.Output(id, replayed) : null;
        }

        /** Whether something is heard on the output. A process that doesn't tell where it plays counts for each. */
        boolean playsOn(OsxAudioDevice output) {
            return StreamEx.of(processes).filter(this::isHeard)
                           .anyMatch(p -> p.outputs().isEmpty() || p.outputs().contains(output.deviceId()));
        }

        /** The id of the first output these processes play on; null when unknown. */
        @Nullable
        String outputOf(List<AudioProcess> of) {
            return StreamEx.of(of).filter(this::isHeard).flatCollection(AudioProcess::outputs)
                           .map(wrapper::deviceUid).filter(Objects::nonNull)
                           .findFirst(uid -> sndCtrl.getDevice(uid) != null).orElse(null);
        }
    }
}
