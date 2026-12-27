package com.getpcpanel.platform.process;

import org.freedesktop.dbus.annotations.DBusInterfaceName;
import org.freedesktop.dbus.interfaces.DBusInterface;

/** KWin's own scripting service. */
@DBusInterfaceName("org.kde.kwin.Scripting")
public interface KwinScripting extends DBusInterface {
    String BUS_NAME = "org.kde.KWin";
    String PATH = "/Scripting";

    /** Loads the script in {@code file} under a name of our choice; the answer is its number, negative when the name is taken. */
    int loadScript(String file, String name);

    boolean unloadScript(String name);

    boolean isScriptLoaded(String name);
}
