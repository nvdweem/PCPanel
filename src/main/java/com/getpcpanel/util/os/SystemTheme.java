package com.getpcpanel.util.os;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import javax.annotation.Nullable;

import org.freedesktop.dbus.connections.impl.DBusConnection;
import org.freedesktop.dbus.types.Variant;

import com.getpcpanel.util.dbus.PortalSettings;
import com.getpcpanel.util.dbus.SessionBus;
import com.sun.jna.Function;
import com.sun.jna.NativeLibrary;
import com.sun.jna.Platform;
import com.sun.jna.Pointer;
import com.sun.jna.platform.win32.Advapi32Util;
import com.sun.jna.platform.win32.WinReg;

import lombok.extern.log4j.Log4j2;

/** Whether the user has the system in dark mode, now. A system that doesn't tell counts as light, as it does for a web page. */
@Log4j2
public final class SystemTheme {
    private SystemTheme() {
    }

    public static boolean isDark() {
        try {
            if (Platform.isWindows()) {
                return Advapi32Util.registryGetIntValue(WinReg.HKEY_CURRENT_USER, "Software\\Microsoft\\Windows\\CurrentVersion\\Themes\\Personalize", "AppsUseLightTheme") == 0;
            }
            return Platform.isMac() ? isMacDark() : Platform.isLinux() && Desktop.isDark();
        } catch (RuntimeException | LinkageError e) {
            log.debug("The system doesn't tell whether it is dark", e);
            return false;
        }
    }

    /** Has the answer ready for when it is first asked for: on Linux the desktop takes a moment. */
    public static void prepare() {
        if (Platform.isLinux()) {
            Desktop.start();
        }
    }

    /** The setting is there in dark mode only. */
    private static boolean isMacDark() {
        var app = NativeLibrary.getInstance("CoreFoundation").getGlobalVariableAddress("kCFPreferencesCurrentApplication").getPointer(0);
        var name = Function.getFunction("CoreFoundation", "CFStringCreateWithCString").invokePointer(new Object[] { null, "AppleInterfaceStyle", 0x08000100 });
        var style = Function.getFunction("CoreFoundation", "CFPreferencesCopyAppValue").invokePointer(new Object[] { name, app });
        release(name);
        release(style);
        return style != null;
    }

    private static void release(@Nullable Pointer object) {
        if (object != null) {
            Function.getFunction("CoreFoundation", "CFRelease").invokeVoid(new Object[] { object });
        }
    }

    /** Linux: followed through the desktop portal, so that asking never waits for the desktop, but for the first time. */
    private static final class Desktop {
        private static final String NAMESPACE = "org.freedesktop.appearance";
        private static final String KEY = "color-scheme";
        private static final int DARK = 1;
        private static final int FIRST_WAIT_MS = 1000;

        private static final CountDownLatch answered = new CountDownLatch(1);
        private static volatile boolean dark;
        private static boolean started;
        private static volatile boolean waited;
        /** Held, as the desktop tells of changes through it. */
        @SuppressWarnings("unused")
        @Nullable private static volatile DBusConnection bus;

        static boolean isDark() {
            start();
            if (!waited) {
                try {
                    if (!answered.await(FIRST_WAIT_MS, TimeUnit.MILLISECONDS)) {
                        log.debug("The desktop portal is slow to tell whether the desktop is dark");
                    }
                    waited = true;
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            return dark;
        }

        static synchronized void start() {
            if (!started) {
                started = true;
                Thread.ofPlatform().daemon().name("desktop-theme").start(Desktop::follow);
            }
        }

        private static void follow() {
            try {
                var connection = SessionBus.connect();
                bus = connection;
                connection.addSigHandler(PortalSettings.SettingChanged.class, changed -> {
                    if (NAMESPACE.equals(changed.namespace) && KEY.equals(changed.key)) {
                        dark = isDark(changed.value);
                    }
                });
                dark = isDark(connection.getRemoteObject(PortalSettings.BUS_NAME, PortalSettings.OBJECT_PATH, PortalSettings.class).Read(NAMESPACE, KEY));
            } catch (Exception | LinkageError e) { // NOSONAR - a desktop without a portal, or no session bus
                log.debug("The desktop doesn't tell whether it is dark", e);
            } finally {
                answered.countDown();
            }
        }

        private static boolean isDark(@Nullable Object value) {
            var inner = value;
            while (inner instanceof Variant<?> variant) {
                inner = variant.getValue();
            }
            return inner instanceof Number number && number.intValue() == DARK;
        }
    }
}
