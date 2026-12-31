package com.getpcpanel.integration.volume;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;
import java.util.function.Predicate;

import org.apache.commons.lang3.StringUtils;

import javax.annotation.Nullable;
import com.getpcpanel.commands.Commands;
import com.getpcpanel.integration.dialvalue.command.CommandSetDialValue;
import com.getpcpanel.integration.volume.command.CommandVolumeProcess;
import com.getpcpanel.integration.volume.platform.AppRef;
import com.getpcpanel.integration.volume.platform.AudioSession;
import com.getpcpanel.integration.volume.platform.AudioSessionEvent;
import com.getpcpanel.integration.volume.platform.EventType;
import com.getpcpanel.integration.volume.platform.ISndCtrl;
import com.getpcpanel.device.DeviceHolder;
import com.getpcpanel.profile.SaveService;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Inject;
import lombok.extern.log4j.Log4j2;
import one.util.streamex.StreamEx;

/**
 * Gives an app that starts playing sound the level PCPanel last gave it ({@link AppLevels}), or else that of the control
 * that names it. Browsers start a new stream on every skip in a video. On by default on Linux, where a new stream starts at the sink's default;
 * off by default on Windows, which restores each app's own volume. Apps in the exception list get the opposite.
 */
@Log4j2
@ApplicationScoped
class NewSessionVolumeService implements IFocusRedirector {
    /** Below a step of the hardware's 0-255 range: a volume read back after setting it can differ by rounding. */
    private static final float VOLUME_EPSILON = 0.002f;
    /** An app may set a volume of its own right after its session starts, as Firefox does; that is part of starting. */
    private static final long STARTING_NANOS = TimeUnit.SECONDS.toNanos(1);

    @Inject DeviceHolder devices;
    @Inject SaveService save;
    @Inject ISndCtrl sndCtrl;
    @Inject AppLevels levels;
    LongSupplier nanoTime = System::nanoTime;

    /** The volume each session (by its key) last had, so force volume reacts to a changed volume only. */
    private final Map<Object, Float> lastVolumes = new ConcurrentHashMap<>();
    /** When each session (by its key) started. */
    private final Map<Object, Long> startedAt = new ConcurrentHashMap<>();

    @Override
    public boolean handleFocusVolumeRequest(String targetProcess, float volume, @Nullable Boolean muted) {
        levels.setFocused(targetProcess, volume);
        return false;
    }

    public boolean onNewAudioSession(@Observes AudioSessionEvent event) {
        if (event.eventType() == EventType.REMOVED) {
            lastVolumes.remove(event.session().key());
            startedAt.remove(event.session().key());
            return false;
        }
        if (event.eventType() == EventType.ADDED) {
            startedAt.put(event.session().key(), nanoTime.getAsLong());
        }
        var volumeChanged = volumeChanged(event.session());
        // Force volume: a session that changed its volume gets its control's level back. Only the volume counts:
        // Windows also reports title and icon changes, and echoes PCPanel's own change of the volume, which would
        // otherwise be re-applied forever.
        // A volume PCPanel just set itself comes along with a mute of the app at the same moment; forcing it would put
        // back the level of another control for the same app.
        var changedByApp = event.eventType() == EventType.CHANGED && volumeChanged && !sndCtrl.isOwnVolume(event.session());
        var forced = changedByApp && save.get().isForceVolume();
        if (event.eventType() != EventType.ADDED && !forced && !(changedByApp && isStarting(event.session()))) {
            return false;
        }

        var session = event.session();
        // Force volume is its own switch: it does not depend on "new apps start at their control's level".
        if (session.executable() == null || !forced && !applies(session) && !namedByRole(session)) {
            return false;
        }

        var direct = hasAppVolume(event);
        var atLevel = hasAppVolumeAtLevel(event);
        var restoring = levels.restoring(session, sndCtrl, l -> l.focus() || direct || atLevel);
        if (!restoring.isEmpty()) {
            StreamEx.of(restoring).limit(sndCtrl.restoresOneSession() ? 1 : restoring.size())
                    .forEach(l -> sndCtrl.restoreSessionVolume(session, l.app(), l.device(), l.volume()));
            // Linux does not report PCPanel's own write back: record it here, so the app going to the volume it had before
            // counts as a change. On Windows, which does report it, that report is then no change.
            lastVolumes.put(session.key(), restoring.get(0).volume());
            return true;
        }
        if (!direct && !atLevel) {
            return false;
        }
        replay(event, direct, atLevel);
        if (forced) {
            lastVolumes.remove(session.key()); // the level is set later, by the controls; the next volume seen is a change
        }
        return true;
    }

    private boolean isStarting(AudioSession session) {
        var started = startedAt.get(session.key());
        return started != null && nanoTime.getAsLong() - started < STARTING_NANOS;
    }

    /** Records the session's volume; returns whether it differs from the last one seen (or is the first). */
    boolean volumeChanged(AudioSession session) {
        var previous = lastVolumes.put(session.key(), session.volume());
        return previous == null || Math.abs(previous - session.volume()) > VOLUME_EPSILON;
    }

    /** Whether this session takes its control's level: the setting, inverted for the apps listed as exceptions. */
    boolean applies(AudioSession session) {
        var s = save.get();
        var excepted = StreamEx.of(s.getNewAppsAtDialLevelExceptions()).anyMatch(session::matches);
        return s.effectiveNewAppsAtDialLevel() != excepted;
    }

    /**
     * Whether an App-volume control names this session by its process role. Such a session always starts at its
     * control's level: Windows keeps one volume per app and gives it to each of the app's sessions as they start, so
     * without this a role would come up at the level last set for the app's other role.
     */
    boolean namedByRole(AudioSession session) {
        Predicate<CommandVolumeProcess> byRole = c -> StreamEx.of(c.getProcessName()).anyMatch(name -> AppRef.parse(name).role() != null && session.matches(name));
        return devices.hasCommandsOf(CommandVolumeProcess.class, byRole)
                || devices.hasCommandsOf(CommandSetDialValue.class, c -> appVolumesIn(c).anyMatch(byRole));
    }

    /** The App volume actions a "Run dial actions at a level" on a dial runs. */
    static StreamEx<CommandVolumeProcess> appVolumesIn(CommandSetDialValue atLevel) {
        return StreamEx.of(atLevel.nestedCommands()).flatCollection(Commands::cmds).select(CommandVolumeProcess.class);
    }

    private boolean hasAppVolume(AudioSessionEvent event) {
        return devices.hasCommandsOf(CommandVolumeProcess.class, c -> isProcessAndDevice(event, c));
    }

    private boolean hasAppVolumeAtLevel(AudioSessionEvent event) {
        return devices.hasCommandsOf(CommandSetDialValue.class, c -> appVolumesIn(c).anyMatch(v -> isProcessAndDevice(event, v)));
    }

    /**
     * Replays the dials whose App volume actions name the session, directly or inside a "Run dial actions at a level"
     * (which holds the session at its own level rather than the dial's).
     */
    private void replay(AudioSessionEvent event, boolean direct, boolean atLevel) {
        log.debug("New session [{}]: applying direct process control", event.session().executable().getName());
        // As a sync, not a turn of the control: "no volume jumps" must not hold back the level being restored or
        // forced, and no overlay pops up for it.
        if (direct) {
            devices.triggerCommandsOf(CommandVolumeProcess.class, s -> s.filterValues(c -> isProcessAndDevice(event, c)), true);
        }
        if (atLevel) {
            devices.triggerCommandsOf(CommandSetDialValue.class, s -> s.filterValues(c -> appVolumesIn(c).anyMatch(v -> isProcessAndDevice(event, v))), true);
        }
    }

    /**
     * Returns {@code true} if the given command names the session. Uses {@link AudioSession#matches} - the same rule
     * the dial itself uses to pick the streams it controls - so a binding that drives a dial also gets its volume
     * restored.
     */
    boolean isProcessAndDevice(AudioSessionEvent event, CommandVolumeProcess c) {
        var session = event.session();
        if (session.executable() == null)
            return false;
        if (c.getProcessName().stream().noneMatch(session::matches)) {
            return false;
        }
        return AppLevels.onDevice(c.getDevice(), session, sndCtrl);
    }
}
