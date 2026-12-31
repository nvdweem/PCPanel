package com.getpcpanel.util.dbus;

import java.nio.file.Files;
import java.nio.file.Path;

import org.freedesktop.dbus.connections.impl.DBusConnection;
import org.freedesktop.dbus.connections.impl.DBusConnectionBuilder;
import org.freedesktop.dbus.exceptions.DBusException;
import org.freedesktop.dbus.interfaces.DBus;

import lombok.extern.log4j.Log4j2;

/** Connections to the user's session D-Bus. */
@Log4j2
public final class SessionBus {
    private SessionBus() {
    }

    /**
     * Connects with the uid given explicitly, so dbus-java never falls back to
     * {@code com.sun.security.auth.module.UnixSystem}, which is unreliable in the native image (#86).
     */
    public static DBusConnection connect() throws DBusException {
        return connect(true);
    }

    /** A connection nothing else in the app uses, for a service that ties something to the connection. */
    public static DBusConnection connectAlone() throws DBusException {
        return connect(false);
    }

    private static DBusConnection connect(boolean shared) throws DBusException {
        return DBusConnectionBuilder.forSessionBus()
                                    .withShared(shared)
                                    .transportConfig()
                                    .configureSasl()
                                    .withSaslUid(currentUid())
                                    .back()
                                    .back()
                                    .build();
    }

    public static boolean hasOwner(DBusConnection bus, String name) throws DBusException {
        return bus.getRemoteObject("org.freedesktop.DBus", "/org/freedesktop/DBus", DBus.class).NameHasOwner(name);
    }

    /** The home directory's owner. */
    private static long currentUid() {
        try {
            if (Files.getAttribute(Path.of(System.getProperty("user.home")), "unix:uid") instanceof Integer uid) {
                return uid.longValue();
            }
        } catch (Exception e) { // NOSONAR - any failure falls back to 0 below
            log.debug("Could not determine the uid from the home directory", e);
        }
        return 0;
    }
}
