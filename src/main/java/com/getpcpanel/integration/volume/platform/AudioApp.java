package com.getpcpanel.integration.volume.platform;

import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;

import org.apache.commons.lang3.StringUtils;

/**
 * An app with sound, as {@link ISndCtrl#audioApps()} lists it.
 *
 * @param name    the name an App volume action stores to control it (what the app picker in the UI stores)
 * @param label   what to call it on screen
 * @param playing whether it plays right now
 */
public record AudioApp(String name, String label, boolean playing) {
    private static final Comparator<AudioApp> ORDER = Comparator.comparing(AudioApp::playing).reversed()
                                                                .thenComparing(AudioApp::label, String.CASE_INSENSITIVE_ORDER);

    /** One entry per app among {@code sessions}, playing when any of its sessions plays, sorted for a picker. */
    public static List<AudioApp> fromSessions(Collection<? extends AudioSession> sessions) {
        var byName = new LinkedHashMap<String, AudioApp>();
        for (var session : sessions) {
            if (session.isSystemSounds()) {
                continue;
            }
            var executable = session.executable() == null ? null : session.executable().getName();
            var name = StringUtils.firstNonBlank(executable, session.title());
            if (name == null) {
                continue;
            }
            var label = StringUtils.defaultIfBlank(session.title(), name);
            byName.merge(name.toLowerCase(), new AudioApp(name, label, session.playing()),
                    (a, b) -> new AudioApp(a.name(), a.label(), a.playing() || b.playing()));
        }
        return sorted(byName.values());
    }

    /** {@code apps} with those playing first, then by label. */
    public static List<AudioApp> sorted(Collection<AudioApp> apps) {
        return apps.stream().sorted(ORDER).toList();
    }
}
