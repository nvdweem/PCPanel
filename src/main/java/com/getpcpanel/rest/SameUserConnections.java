package com.getpcpanel.rest;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.OptionalInt;
import java.util.WeakHashMap;

import org.apache.commons.lang3.StringUtils;
import org.apache.commons.lang3.SystemUtils;
import org.eclipse.microprofile.config.inject.ConfigProperty;

import io.vertx.core.http.HttpConnection;
import io.vertx.core.http.HttpServerRequest;
import io.vertx.core.net.SocketAddress;
import jakarta.enterprise.context.ApplicationScoped;
import lombok.extern.log4j.Log4j2;

/**
 * Tells whether a connection to the local server was made by a program of the user PCPanel runs as. The loopback address is
 * shared by every account on the computer, so without this another account's program can connect like the user's own
 * browser does: it could redeem the link that opens the UI (whose address is on a command line every account can read)
 * and be sent the UI's session cookie by the browser, which sends a cookie to every port of a host.
 * <p>
 * Linux lists every TCP connection with the user that owns its socket ({@code /proc/net/tcp}); a connection whose owner is
 * someone else is refused. One that isn't listed, or a table that can't be read, is let through: the other checks still apply.
 */
@Log4j2
@ApplicationScoped
public class SameUserConnections {
    private static final List<Path> TABLES = List.of(Path.of("/proc/net/tcp"), Path.of("/proc/net/tcp6"));
    /** A connection that has ended is listed without its owner for a while. */
    private static final String TIME_WAIT = "06";

    @ConfigProperty(name = "pcpanel.http.same-user-only", defaultValue = "true")
    boolean enabled;

    private final OptionalInt self = SystemUtils.IS_OS_LINUX ? ownUser() : OptionalInt.empty();
    private final Map<HttpConnection, Boolean> known = Collections.synchronizedMap(new WeakHashMap<>());

    /** Whether {@code request} may be served: false only when its connection is known to be another user's. */
    boolean allowed(HttpServerRequest request) {
        if (!enabled || self.isEmpty()) {
            return true;
        }
        // the owner of a connection never changes, and a browser sends many requests over one
        return known.computeIfAbsent(request.connection(), connection -> ofThisUser(request.remoteAddress(), request.localAddress()));
    }

    private boolean ofThisUser(SocketAddress client, SocketAddress server) {
        if (client == null || server == null || client.hostAddress() == null) {
            return true;
        }
        var owner = ownerOf(client.hostAddress(), client.port(), server.port());
        if (owner.isPresent() && owner.getAsInt() != self.getAsInt()) {
            log.warn("Refused a connection to PCPanel from a program of another user (uid {})", owner.getAsInt());
            return false;
        }
        return true;
    }

    /**
     * The user that owns the socket a connection to {@code serverPort} was made with, as the kernel tells now. A program
     * that can use IPv6 often makes its IPv4 connections with an IPv6 socket, which only the second table lists.
     */
    static OptionalInt ownerOf(String clientAddress, int clientPort, int serverPort) {
        var owner = OptionalInt.empty();
        for (var table : TABLES) {
            try {
                owner = owner.isPresent() || !Files.exists(table) ? owner : ownerOf(Files.readAllLines(table), clientAddress, clientPort, serverPort);
            } catch (IOException | RuntimeException e) {
                log.debug("{} can't be read", table, e);
            }
        }
        return owner;
    }

    /**
     * The user that owns the socket a connection from {@code clientAddress:clientPort} to {@code serverPort} was made with,
     * as the lines of {@code /proc/net/tcp} or {@code tcp6} tell; empty when it isn't listed with an owner.
     */
    static OptionalInt ownerOf(List<String> table, String clientAddress, int clientPort, int serverPort) {
        var addresses = hex(clientAddress);
        var from = String.format("%04X", clientPort);
        var to = String.format("%04X", serverPort);
        for (var line : table) {
            var fields = StringUtils.split(line);
            // sl local_address rem_address st tx_queue:rx_queue tr:tm->when retrnsmt uid timeout inode ...
            if (fields.length < 10 || !fields[1].contains(":") || !fields[2].endsWith(":" + to) || TIME_WAIT.equals(fields[3])) {
                continue;
            }
            var local = fields[1].toUpperCase(Locale.ROOT);
            var address = StringUtils.substringBeforeLast(local, ":");
            if (!local.endsWith(":" + from) || addresses.stream().noneMatch(address::endsWith)) {
                continue;
            }
            try {
                // a socket its program has let go of has no file and so no owner
                if (Long.parseLong(fields[9]) != 0) {
                    return OptionalInt.of(Integer.parseUnsignedInt(fields[7]));
                }
            } catch (NumberFormatException e) {
                log.debug("Unreadable line in the connection table: {}", line);
            }
        }
        return OptionalInt.empty();
    }

    /** An IPv4 address as the table writes it: its four bytes as hex, in the processor's byte order (so both are tried). */
    private static List<String> hex(String address) {
        var parts = StringUtils.split(address, '.');
        var result = new ArrayList<String>();
        if (parts.length == 4) {
            try {
                var bytes = new int[4];
                for (var i = 0; i < 4; i++) {
                    bytes[i] = Integer.parseInt(parts[i]);
                }
                result.add(String.format("%02X%02X%02X%02X", bytes[3], bytes[2], bytes[1], bytes[0]));
                result.add(String.format("%02X%02X%02X%02X", bytes[0], bytes[1], bytes[2], bytes[3]));
            } catch (NumberFormatException e) {
                return List.of();
            }
        }
        return result;
    }

    /** The user this process creates sockets as. */
    private static OptionalInt ownUser() {
        try {
            for (var line : Files.readAllLines(Path.of("/proc/self/status"))) {
                if (line.startsWith("Uid:")) {
                    return OptionalInt.of(Integer.parseUnsignedInt(StringUtils.split(line)[2]));
                }
            }
        } catch (IOException | RuntimeException e) {
            log.debug("Own user can't be read", e);
        }
        return OptionalInt.empty();
    }
}
