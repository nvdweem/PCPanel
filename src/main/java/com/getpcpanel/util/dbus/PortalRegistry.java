package com.getpcpanel.util.dbus;

import java.util.Map;

import org.freedesktop.dbus.annotations.DBusInterfaceName;
import org.freedesktop.dbus.interfaces.DBusInterface;
import org.freedesktop.dbus.types.Variant;

/** Tells the desktop portal which app a connection is, for an app outside a sandbox. */
@DBusInterfaceName("org.freedesktop.host.portal.Registry")
public interface PortalRegistry extends DBusInterface {
    /** Once on a connection, before anything else is asked on it; the app's {@code .desktop} file must be installed. */
    void Register(String appId, Map<String, Variant<?>> options);
}
