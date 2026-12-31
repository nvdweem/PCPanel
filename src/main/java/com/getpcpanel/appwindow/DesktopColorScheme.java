package com.getpcpanel.appwindow;

import java.util.Optional;

import javax.annotation.Nullable;

import com.sun.jna.Callback;
import com.sun.jna.NativeLibrary;
import com.sun.jna.Pointer;

/**
 * The desktop's light or dark mode on Linux, as the desktop portal tells it, which works alike on KDE and GNOME and
 * inside a Flatpak. A change arrives on the thread that runs the GTK main loop.
 */
final class DesktopColorScheme {
    private static final String PORTAL = "org.freedesktop.portal.Desktop";
    private static final String PORTAL_PATH = "/org/freedesktop/portal/desktop";
    private static final String SETTINGS = "org.freedesktop.portal.Settings";
    private static final String NAMESPACE = "org.freedesktop.appearance";
    private static final String KEY = "color-scheme";
    private static final int SESSION_BUS = 2;
    private static final int TIMEOUT_MS = 1000;
    private static final int DARK = 1;
    private static final int LIGHT = 2;

    /** A {@code GDBusSignalCallback}. */
    public interface DBusSignalProc extends Callback {
        void invoke(Pointer connection, Pointer sender, Pointer path, Pointer iface, Pointer signal, Pointer parameters, Pointer data);
    }

    private final NativeLibrary glib;
    private final NativeLibrary gio;
    private final @Nullable Pointer bus;
    // Held so it stays alive while GLib may call it.
    private final DBusSignalProc onChange;
    private Optional<Boolean> dark;

    DesktopColorScheme(NativeLibrary glib, NativeLibrary gio, Runnable changed) {
        this.glib = glib;
        this.gio = gio;
        onChange = (connection, sender, path, iface, signal, parameters, data) -> {
            dark = read();
            changed.run();
        };
        bus = gio.getFunction("g_bus_get_sync").invokePointer(new Object[] { SESSION_BUS, null, null });
        if (bus != null) {
            gio.getFunction("g_dbus_connection_signal_subscribe").invokeInt(new Object[] {
                    bus, PORTAL, SETTINGS, "SettingChanged", PORTAL_PATH, NAMESPACE, 0, onChange, null, null });
        }
        dark = read();
    }

    /** Whether the desktop is dark; empty when it has no preference or does not tell. */
    Optional<Boolean> prefersDark() {
        return dark;
    }

    private Optional<Boolean> read() {
        if (bus == null) {
            return Optional.empty();
        }
        var question = glib.getFunction("g_variant_new").invokePointer(new Object[] { "(ss)", NAMESPACE, KEY });
        var answer = gio.getFunction("g_dbus_connection_call_sync").invokePointer(new Object[] {
                bus, PORTAL, PORTAL_PATH, SETTINGS, "Read", question, null, 0, TIMEOUT_MS, null, null });
        if (answer == null) {
            return Optional.empty();
        }
        // The answer is (v), and Read wraps the number in a variant of its own.
        var value = glib.getFunction("g_variant_get_child_value").invokePointer(new Object[] { answer, 0L });
        unref(answer);
        while ("v".equals(type(value))) {
            var inner = glib.getFunction("g_variant_get_variant").invokePointer(new Object[] { value });
            unref(value);
            value = inner;
        }
        var scheme = "u".equals(type(value)) ? glib.getFunction("g_variant_get_uint32").invokeInt(new Object[] { value }) : 0;
        unref(value);
        return switch (scheme) {
            case DARK -> Optional.of(true);
            case LIGHT -> Optional.of(false);
            default -> Optional.empty();
        };
    }

    private String type(Pointer variant) {
        return glib.getFunction("g_variant_get_type_string").invokeString(new Object[] { variant }, false);
    }

    private void unref(Pointer variant) {
        glib.getFunction("g_variant_unref").invokeVoid(new Object[] { variant });
    }
}
