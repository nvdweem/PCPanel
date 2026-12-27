package com.getpcpanel.platform.process;

import org.freedesktop.dbus.annotations.DBusInterfaceName;
import org.freedesktop.dbus.interfaces.DBusInterface;

/** What PCPanel's scripts in KWin ({@code src/main/resources/kwin/}) call on PCPanel's own bus connection. */
@DBusInterfaceName("com.getpcpanel.Kwin")
public interface KwinListener extends DBusInterface {
    /** Followed by the name of the script. */
    String PATH = "/com/getpcpanel/Kwin/";

    /** JSON, as KWin sends a number as whatever type it happens to have. */
    void Tell(String json);
}
