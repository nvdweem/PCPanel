package com.getpcpanel.integration.keyboard.platform.linux;

import java.util.List;
import java.util.Map;

import javax.annotation.Nullable;

import org.apache.commons.lang3.StringUtils;

import com.getpcpanel.platform.LinuxBuild;
import com.getpcpanel.shortcuts.ModifierKeys;
import com.getpcpanel.shortcuts.ShortcutKeys;
import com.getpcpanel.util.io.FileUtil;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

/** Global shortcuts on Linux: through the desktop on Wayland, where an X11 program only gets the keys of other X11 programs, else through X11. */
@ApplicationScoped
@LinuxBuild
class LinuxShortcutKeys implements ShortcutKeys {
    private final ShortcutKeys session;

    @Inject
    LinuxShortcutKeys(FileUtil files) {
        var env = System.getenv();
        session = StringUtils.isNotBlank(env.get("WAYLAND_DISPLAY")) ? new PortalShortcutKeys(files.getFile("shortcuts-allowed.txt").toPath(), desktopName(env)) : new X11ShortcutKeys();
    }

    static String desktopName(Map<String, String> env) {
        var desktop = StringUtils.defaultString(env.get("XDG_CURRENT_DESKTOP"));
        return StringUtils.containsIgnoreCase(desktop, "GNOME") ? "GNOME" : StringUtils.containsIgnoreCase(desktop, "KDE") ? "KDE" : "your desktop";
    }

    @Override
    public void apply(List<Wanted> wanted, Listener listener) {
        session.apply(wanted, listener);
    }

    @Override
    public State state(String id) {
        return session.state(id);
    }

    @Override
    public void pause(boolean paused) {
        session.pause(paused);
    }

    @Nullable
    @Override
    public String desktop() {
        return session.desktop();
    }

    @Override
    public void ask() {
        session.ask();
    }

    @Nullable
    @Override
    public String unavailable() {
        return session.unavailable();
    }

    @Override
    @Nullable
    public ModifierKeys modifierKeys() {
        return session.modifierKeys();
    }

    @Override
    public void close() {
        session.close();
    }
}
