package com.getpcpanel.integration.display.platform.linux;

import org.freedesktop.dbus.annotations.DBusInterfaceName;
import org.freedesktop.dbus.interfaces.DBusInterface;
import org.freedesktop.dbus.types.UInt32;

/** One monitor of KDE Plasma's brightness service ({@code org.kde.ScreenBrightness}, session bus); its state is in its properties. */
@DBusInterfaceName("org.kde.ScreenBrightness.Display")
public interface KdeScreenBrightness extends DBusInterface {
    /** Leaves out Plasma's own brightness popup. */
    UInt32 NO_INDICATOR = new UInt32(1);

    /** {@code brightness}: 0 to the monitor's {@code MaxBrightness}. */
    void SetBrightness(int brightness, UInt32 flags);
}
