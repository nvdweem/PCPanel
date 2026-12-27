package com.getpcpanel.integration.keyboard.platform.linux;

import java.util.List;
import java.util.Map;

import javax.annotation.Nullable;

import org.apache.commons.lang3.StringUtils;
import org.freedesktop.dbus.connections.impl.DBusConnection;
import org.freedesktop.dbus.connections.impl.DBusConnectionBuilder;

import com.getpcpanel.integration.media.PolledMediaPlayback;
import com.getpcpanel.platform.LinuxBuild;
import com.getpcpanel.util.os.ProcessHelper;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

/**
 * The MPRIS players on the session D-Bus and their {@code PlaybackStatus} (and what they play, while asked for), through one connection kept open by the
 * polling thread. A player's app is the last part of its bus name ({@code org.mpris.MediaPlayer2.spotify} → {@code spotify}).
 */
@LinuxBuild
@ApplicationScoped
class LinuxMediaPlayback extends PolledMediaPlayback {
    @Inject
    ProcessHelper processes;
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
        List<String> players;
        try {
            players = LinuxMprisMediaControl.players(connection);
        } catch (Exception e) { // a connection that fails is replaced on the next read
            var failed = connection;
            connection = null;
            failed.disconnect();
            throw e;
        }
        var statuses = LinuxMprisMediaControl.readStatuses(connection, players, new HostMpris(processes));
        var songs = songsWanted() ? LinuxMprisMediaControl.readSongs(connection, players, new HostMpris(processes)) : Map.<String, Song>of();
        return players.stream().filter(statuses::containsKey).map(name -> {
            var app = StringUtils.substringBefore(StringUtils.removeStart(name, LinuxMprisMediaControl.MPRIS_PREFIX), ".instance");
            return new Session(app, switch (statuses.get(name)) {
                case "Playing" -> Status.playing;
                case "Paused" -> Status.paused;
                default -> Status.stopped;
            }, songs.get(name));
        }).toList();
    }
}
