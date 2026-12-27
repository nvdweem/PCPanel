package com.getpcpanel.integration.volume;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.getpcpanel.integration.volume.platform.AudioSession;
import com.getpcpanel.integration.volume.platform.ISndCtrl;
import com.getpcpanel.integration.volume.platform.PlaybackGate;
import com.getpcpanel.util.concurrent.AskedReader;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;

/** Which apps play sound now, by {@link AudioTemplateNamespace#appKey}, read a few times a second while something asks. */
@ApplicationScoped
public class PlayingApps {
    private static final long EVERY_MS = 250;
    /** How long after its last sound an app still plays: the silence between two words or songs. */
    static final long HOLD_MS = 1_000;

    @Inject Instance<PlaybackGate> gates;
    @Inject Instance<ISndCtrl> sndCtrl;
    /** This reader's own gate, as one belongs to a single thread. */
    private PlaybackGate gate;
    private final Map<String, Long> heardAt = new HashMap<>();
    private final AskedReader<Set<String>> playing = new AskedReader<>("playing-apps", EVERY_MS, Set.of(), () -> read(System.currentTimeMillis()));

    public boolean isPlaying(String appKey) {
        return playing.get().contains(appKey);
    }

    public boolean awaitFirst(long millis) {
        return playing.awaitFirst(millis);
    }

    Set<String> read(long now) {
        if (gate == null) {
            gate = gates.get();
        }
        var check = gate.check();
        for (var session : sndCtrl.get().getAllSessions()) {
            if (check.any(List.of(name(session)))) {
                heardAt.put(AudioTemplateNamespace.appKey(session), now);
            }
        }
        heardAt.values().removeIf(at -> now - at > HOLD_MS);
        return Set.copyOf(heardAt.keySet());
    }

    private static String name(AudioSession session) {
        return session.executable() == null ? String.valueOf(session.title()) : session.executable().getName();
    }
}
