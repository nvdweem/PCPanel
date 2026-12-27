package com.getpcpanel.platform.process;

import org.freedesktop.dbus.annotations.DBusInterfaceName;
import org.freedesktop.dbus.interfaces.DBusInterface;

/** A script loaded into KWin, at {@code /Scripting/Script<number>} (in Plasma 5 at {@code /<number>}). */
@DBusInterfaceName("org.kde.kwin.Script")
public interface KwinScript extends DBusInterface {
    void run();
}
