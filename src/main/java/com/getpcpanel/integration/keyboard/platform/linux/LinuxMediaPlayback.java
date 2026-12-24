package com.getpcpanel.integration.keyboard.platform.linux;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import javax.annotation.Nullable;

import org.apache.commons.lang3.StringUtils;
import org.freedesktop.dbus.connections.impl.DBusConnection;
import org.freedesktop.dbus.connections.impl.DBusConnectionBuilder;
import org.freedesktop.dbus.interfaces.DBus;
import org.freedesktop.dbus.interfaces.Properties;

import com.getpcpanel.integration.media.PolledMediaPlayback;
import com.getpcpanel.platform.LinuxBuild;

import jakarta.enterprise.context.ApplicationScoped;
import lombok.extern.log4j.Log4j2;

/**
 * The MPRIS players on the session D-Bus and their {@code PlaybackStatus}, through one connection kept open by the
 * polling thread. A player's app is the last part of its bus name ({@code org.mpris.MediaPlayer2.spotify} → {@code spotify}).
 */
@Log4j2
@LinuxBuild
@ApplicationScoped
class LinuxMediaPlayback extends PolledMediaPlayback {
    @Nullable private DBusConnection connection;

    @Override
    protected List<Session> read() throws Exception {
        if (connection == null) {
            connection = DBusConnectionBuilder.forSessionBus()
                                              .transportConfig()
                                              .configureSasl()
                                              .withSaslUid(LinuxMprisMediaControl.currentUid())
                                              .back()
                                              .back()
                                              .build();
        }
        String[] names;
        try {
            names = connection.getRemoteObject("org.freedesktop.DBus", "/org/freedesktop/DBus", DBus.class).ListNames();
        } catch (Exception e) { // a connection that fails is replaced on the next read
            var failed = connection;
            connection = null;
            failed.disconnect();
            throw e;
        }
        var sessions = new ArrayList<Session>();
        for (var name : Arrays.stream(names).filter(n -> n.startsWith(LinuxMprisMediaControl.MPRIS_PREFIX)).toList()) {
            try {
                var props = connection.getRemoteObject(name, LinuxMprisMediaControl.MPRIS_PATH, Properties.class);
                Object status = props.Get(LinuxMprisMediaControl.PLAYER_IFACE, "PlaybackStatus");
                var app = StringUtils.substringBefore(StringUtils.removeStart(name, LinuxMprisMediaControl.MPRIS_PREFIX), ".instance");
                sessions.add(new Session(app, switch (String.valueOf(status)) {
                    case "Playing" -> Status.playing;
                    case "Paused" -> Status.paused;
                    default -> Status.stopped;
                }));
            } catch (Exception e) { // NOSONAR - a player that hides PlaybackStatus is left out
                log.debug("Could not read PlaybackStatus from {}", name, e);
            }
        }
        return sessions;
    }
}
