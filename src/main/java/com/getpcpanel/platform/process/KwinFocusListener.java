package com.getpcpanel.platform.process;

import org.freedesktop.dbus.annotations.DBusInterfaceName;
import org.freedesktop.dbus.interfaces.DBusInterface;

/** What PCPanel's script in KWin ({@code src/main/resources/kwin/focus.js}) calls on PCPanel's own bus connection. */
@DBusInterfaceName("com.getpcpanel.KwinFocus")
public interface KwinFocusListener extends DBusInterface {
    String PATH = "/com/getpcpanel/KwinFocus";

    /** Texts, since KWin sends a number as whatever type it happens to have. The process id is 0 while no window is in front. */
    void Focused(String pid, String windowClass, String title);
}
