package com.getpcpanel.integration.volume.overlay;

import java.nio.file.Files;
import java.nio.file.Path;

import javax.annotation.Nullable;

import org.freedesktop.dbus.connections.impl.DBusConnection;
import org.freedesktop.dbus.connections.impl.DBusConnectionBuilder;
import org.freedesktop.dbus.exceptions.DBusException;
import org.freedesktop.dbus.interfaces.DBus;

import lombok.extern.log4j.Log4j2;

/**
 * KDE Plasma's own volume OSD ({@link KdeOsdService} on {@code org.kde.plasmashell}): the bar Plasma shows for its volume
 * keys. Repeated calls update it in place, and it hides by itself. Plasma decides how it looks and where it is.
 */
@Log4j2
class KdeOsdSurface implements OverlaySurface {
    private static final String PLASMA_BUS = "org.kde.plasmashell";
    private static final String OSD_PATH = "/org/kde/osdService";
    /** A single D-Bus hiccup only skips a frame; after this many in a row the next surface takes over. */
    private static final int MAX_CONSECUTIVE_FAILURES = 10;

    /** Null until looked for, which happens once: Plasma doesn't appear in a session that began without it. */
    @Nullable private Boolean found;
    @Nullable private KdeOsdService osd;
    private int consecutiveFailures;

    @Override
    public synchronized boolean available() {
        if (found == null) {
            try {
                osd = find();
            } catch (Exception e) { // NOSONAR - no session bus is no Plasma
                log.debug("Could not look for the KDE Plasma volume OSD", e);
            } catch (LinkageError e) {
                log.warn("This build cannot talk to KDE Plasma's volume OSD", e);
            }
            found = osd != null;
            if (found) {
                log.debug("KDE Plasma's volume OSD is there for the overlay");
            }
        }
        return found;
    }

    @Override
    public boolean drawnByDesktop() {
        return true;
    }

    @Override
    public boolean show(OverlayFrame frame) {
        if (frame.pictureOnly()) {
            return false;
        }
        var content = frame.content();
        try {
            if (content.position() >= 0) {
                osd.volumeChanged(Math.clamp(Math.round(content.position() * 100f), 0, 100));
            } else {
                osd.showText("audio-card", content.name().isBlank() ? "PCPanel" : content.name()); // what a button did
            }
            consecutiveFailures = 0;
        } catch (RuntimeException e) {
            consecutiveFailures++;
            log.debug("KDE OSD failure #{}", consecutiveFailures, e);
            if (consecutiveFailures >= MAX_CONSECUTIVE_FAILURES) {
                log.warn("The KDE Plasma volume OSD does not answer: {}", e.toString());
                synchronized (this) {
                    found = false;
                }
                return false;
            }
        }
        return true;
    }

    @Override
    public void hide() {
        // Plasma does
    }

    @Nullable
    private static KdeOsdService find() throws DBusException {
        var connection = DBusConnectionBuilder.forSessionBus()
                                              .transportConfig()
                                              .configureSasl()
                                              // Supply the uid explicitly so dbus-java never falls back to
                                              // com.sun.security.auth.module.UnixSystem (unreliable in the native image, #86).
                                              .withSaslUid(currentUid())
                                              .back()
                                              .back()
                                              .build();
        if (hasOwner(connection, PLASMA_BUS)) {
            return connection.getRemoteObject(PLASMA_BUS, OSD_PATH, KdeOsdService.class);
        }
        connection.disconnect();
        return null;
    }

    private static boolean hasOwner(DBusConnection connection, String busName) {
        try {
            return connection.getRemoteObject("org.freedesktop.DBus", "/org/freedesktop/DBus", DBus.class).NameHasOwner(busName);
        } catch (Exception e) { // NOSONAR - treat any probe error as "not available"
            return false;
        }
    }

    /**
     * Resolves the current user's uid without {@code com.sun.security.auth.module.UnixSystem}, whose
     * JNI backing is not reliably present in a GraalVM native image (#86). The home directory is owned
     * by the user's uid, so its {@code unix:uid} attribute gives it.
     */
    private static long currentUid() {
        try {
            var home = System.getProperty("user.home");
            if (home != null && Files.getAttribute(Path.of(home), "unix:uid") instanceof Integer uid) {
                return uid.longValue();
            }
        } catch (Exception e) { // NOSONAR - any failure falls back to 0 below
            log.debug("Could not determine uid via file attributes, falling back to 0", e);
        }
        return 0;
    }
}
