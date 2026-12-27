package com.getpcpanel.platform.process;

import org.freedesktop.dbus.annotations.DBusInterfaceName;
import org.freedesktop.dbus.interfaces.DBusInterface;

/** KWin's own scripting service. */
@DBusInterfaceName("org.kde.kwin.Scripting")
public interface KwinScripting extends DBusInterface {
    String BUS_NAME = "org.kde.KWin";
    String PATH = "/Scripting";

    /**
     * Loads the script in {@code file} under a name of our choice; negative when the name is taken. The number it answers is
     * no use for running it: KWin counts the loaded scripts, so after an unload it can give the number of another one.
     */
    int loadScript(String file, String name);

    /** Runs every loaded script that does not run yet. */
    void start();

    boolean unloadScript(String name);

    boolean isScriptLoaded(String name);
}
