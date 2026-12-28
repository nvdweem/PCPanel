package com.getpcpanel.integration.volume;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import javax.annotation.Nullable;

import org.apache.commons.io.FilenameUtils;
import org.apache.commons.lang3.StringUtils;

import com.getpcpanel.integration.volume.platform.AudioSessionEvent;
import com.getpcpanel.integration.volume.platform.EventType;
import com.getpcpanel.integration.volume.platform.ISndCtrl;
import com.getpcpanel.integration.volume.platform.MuteType;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Inject;
import one.util.streamex.StreamEx;

/**
 * Mutes and unmutes apps along with a control's volume. The system remembers an app's mute while the app plays nothing, and
 * a silent app can't be unmuted: one muted at 0 whose control has gone up since is unmuted once it plays again.
 */
@ApplicationScoped
public class MutedAtZero {
    /** {@code source}: what the control that muted the app acts on; {@code released}: that control is above 0 again. */
    private record Muted(String app, @Nullable String device, Object source, boolean released) {
    }

    @Inject ISndCtrl sndCtrl;

    private final Map<List<String>, Muted> apps = new LinkedHashMap<>();

    /**
     * @param source what the control acts on, which stays the same while the apps an app group stands for change
     * @param device only the apps' sound on this output; blank or {@code *} is every one
     */
    public void set(Object source, Collection<String> targets, @Nullable String device, boolean muted) {
        sndCtrl.muteProcesses(new HashSet<>(targets), device, muted ? MuteType.mute : MuteType.unmute);
        // A focused app comes as the path of its program, which no session goes by.
        var names = StreamEx.of(targets).map(FilenameUtils::getName).toSet();
        if (muted) {
            synchronized (apps) {
                names.forEach(app -> apps.put(key(app, device), new Muted(app, device, source, false)));
            }
        } else {
            release(source, StreamEx.of(names).map(app -> key(app, device)).toSet());
        }
    }

    /** Of the apps this control muted, the ones playing now are unmuted (its app group may have lost some) and the silent ones later. */
    private void release(Object source, Set<List<String>> raised) {
        synchronized (apps) {
            if (apps.isEmpty()) {
                return;
            }
        }
        var sessions = sndCtrl.getAllSessions(); // not under the lock, which a new session waits for while it holds the platform's own
        var left = new ArrayList<Muted>();
        synchronized (apps) {
            for (var it = apps.entrySet().iterator(); it.hasNext(); ) {
                var entry = it.next();
                var app = entry.getValue();
                var unmuted = raised.contains(entry.getKey());
                if (!unmuted && !source.equals(app.source())) {
                    continue;
                }
                if (sessions.stream().noneMatch(s -> s.matches(app.app()))) {
                    entry.setValue(new Muted(app.app(), app.device(), app.source(), true));
                    continue;
                }
                it.remove();
                if (!unmuted) {
                    left.add(app);
                }
            }
        }
        left.forEach(this::unmute);
    }

    public void onSession(@Observes AudioSessionEvent event) {
        if (event.eventType() != EventType.ADDED) {
            return;
        }
        List<Muted> unmute;
        synchronized (apps) {
            unmute = StreamEx.ofValues(apps).filter(m -> m.released() && event.session().matches(m.app())).toList();
            apps.values().removeAll(unmute);
        }
        unmute.forEach(this::unmute);
    }

    private void unmute(Muted app) {
        sndCtrl.muteProcesses(Set.of(app.app()), app.device(), MuteType.unmute);
    }

    private static List<String> key(String app, @Nullable String device) {
        return List.of(StringUtils.lowerCase(app), "*".equals(device) ? "" : StringUtils.defaultString(device));
    }
}
