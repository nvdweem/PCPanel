package com.getpcpanel.platform.process;

import java.util.List;

import org.freedesktop.dbus.annotations.DBusInterfaceName;
import org.freedesktop.dbus.interfaces.DBusInterface;

/** What PCPanel's GNOME Shell extension ({@code src/main/resources/gnome-extension/}) answers on the session bus. */
@DBusInterfaceName("com.getpcpanel.FocusedWindow")
public interface GnomeFocusedWindow extends DBusInterface {
    String BUS_NAME = "com.getpcpanel.FocusedWindow";
    String PATH = "/com/getpcpanel/FocusedWindow";
    /** The bus name PCPanel holds: the extension answers its owner only. */
    String CLIENT_NAME = "com.getpcpanel.PCPanel.Focus";

    /** The process id, the window class and (of a Steam game only, else empty) the title of the window in front; empty while there is none. */
    List<String> Get();

    /**
     * Four texts per window: the process id, the window class, the title (empty unless the user allows titles, but for a
     * Steam game's) and {@code attention} when it asks for that, else empty.
     */
    List<String> Windows();
}
