package com.getpcpanel.integration.volume;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

import javax.annotation.Nullable;

import org.apache.commons.io.FilenameUtils;
import org.apache.commons.lang3.StringUtils;

import com.getpcpanel.integration.volume.platform.AppRef;
import com.getpcpanel.integration.volume.platform.AudioSession;
import com.getpcpanel.integration.volume.platform.ISndCtrl;

import jakarta.enterprise.context.ApplicationScoped;
import one.util.streamex.StreamEx;

/**
 * The level PCPanel last gave each app, whichever control or action did. Several controls can set one app (a slider, a fader
 * on another device, the focus dial), and only the one used last is at the level the app has.
 */
@ApplicationScoped
public class AppLevels {
    private record Target(String app, String device) {
    }

    /** A level for the app, or for its sessions on {@code device} only (blank is every device). {@code focus}: set by a focus dial. */
    record Level(String app, String device, float volume, boolean focus) {
        boolean covers(AudioSession session, ISndCtrl sndCtrl) {
            return session.matches(app) && onDevice(device, session, sndCtrl);
        }
    }

    /** In the order they were set, the last one last. */
    private final Map<Target, Level> levels = new LinkedHashMap<>();

    /** {@code apps} as an App volume action names them; an app group isn't one of them, as its apps differ from moment to moment. */
    public void set(Collection<String> apps, @Nullable String device, float volume) {
        StreamEx.of(apps).filter(StringUtils::isNotBlank).remove(EverythingElse::isToken).forEach(app -> put(app, device, volume, false));
    }

    /** {@code application} as the focused window is identified: a name, an app id or a path. */
    void setFocused(@Nullable String application, float volume) {
        var app = FilenameUtils.getName(application);
        if (StringUtils.isNotBlank(app)) {
            put(app, null, volume, true);
        }
    }

    private synchronized void put(String app, @Nullable String device, float volume, boolean focus) {
        var target = new Target(StringUtils.lowerCase(app), "*".equals(device) ? "" : StringUtils.defaultString(device));
        levels.remove(target);
        levels.put(target, new Level(app, target.device(), volume, focus));
    }

    /**
     * What to set to give the session its last level, in this order: that level, and then the later ones for only a part of
     * the same app (one of its processes, or one device), which setting the first would undo. Empty when it has none.
     */
    synchronized List<Level> restoring(AudioSession session, ISndCtrl sndCtrl, Predicate<Level> filter) {
        var all = List.copyOf(levels.values());
        for (var i = all.size() - 1; i >= 0; i--) {
            var last = all.get(i);
            if (filter.test(last) && last.covers(session, sndCtrl)) {
                var name = AppRef.nameOf(last.app());
                return StreamEx.of(all.subList(i + 1, all.size())).filter(l -> name.equalsIgnoreCase(AppRef.nameOf(l.app()))).prepend(last).toList();
            }
        }
        return List.of();
    }

    /** Blank is every output device; a chosen one only its own sessions (where the platform knows a session's device). */
    static boolean onDevice(@Nullable String device, AudioSession session, ISndCtrl sndCtrl) {
        return session.deviceId() == null || ISndCtrl.playsOn(sndCtrl, device, session);
    }
}
