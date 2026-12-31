package com.getpcpanel.rest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.OptionalInt;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;

import io.vertx.core.Vertx;

class SameUserConnectionsTest {
    private static final String HEADER = "  sl  local_address rem_address   st tx_queue rx_queue tr tm->when retrnsmt   uid  timeout inode";
    private static final List<String> TABLE = List.of(HEADER,
            "   0: 0100007F:1DE6 00000000:0000 0A 00000000:00000000 00:00000000 00000000  1000        0 248 1 0000000000000000 100 0 0 10 0",
            "   1: 0100007F:D431 0100007F:1DE6 01 00000000:00000000 00:00000000 00000000  1000        0 3146 2 0000000000000000 20 4 30 10 -1",
            "   2: 0100007F:1DE6 0100007F:D431 01 00000000:00000000 00:00000000 00000000  1000        0 3147 2 0000000000000000 20 4 30 10 -1",
            "   3: 0100007F:D432 0100007F:1DE6 01 00000000:00000000 00:00000000 00000000  1001        0 3150 2 0000000000000000 20 4 30 10 -1",
            "   4: 0100007F:D433 0100007F:1DE6 06 00000000:00000000 03:0000027F 00000000     0        0 0 3 0000000000000000",
            "   5: 0100007F:D434 0100007F:1DE6 01 00000000:00000000 00:00000000 00000000     0        0 0 2 0000000000000000 20 4 30 10 -1",
            "   6: 0200007F:D435 0100007F:1DE6 01 00000000:00000000 00:00000000 00000000  1002        0 3160 2 0000000000000000 20 4 30 10 -1",
            "   7: 0100007F:D431 0100007F:0050 01 00000000:00000000 00:00000000 00000000  1003        0 3170 2 0000000000000000 20 4 30 10 -1");

    @Test
    void aConnectionIsOwnedByWhoMadeIt() {
        assertEquals(OptionalInt.of(1000), SameUserConnections.ownerOf(TABLE, "127.0.0.1", 0xD431, 7654));
        assertEquals(OptionalInt.of(1001), SameUserConnections.ownerOf(TABLE, "127.0.0.1", 0xD432, 7654));
    }

    @Test
    void anotherLoopbackAddressWithTheSamePortIsAnotherConnection() {
        assertEquals(OptionalInt.of(1002), SameUserConnections.ownerOf(TABLE, "127.0.0.2", 0xD435, 7654));
        assertEquals(OptionalInt.empty(), SameUserConnections.ownerOf(TABLE, "127.0.0.1", 0xD435, 7654));
    }

    @Test
    void aConnectionWithoutAnOwnerIsNotKnown() {
        assertEquals(OptionalInt.empty(), SameUserConnections.ownerOf(TABLE, "127.0.0.1", 0xD433, 7654), "ended");
        assertEquals(OptionalInt.empty(), SameUserConnections.ownerOf(TABLE, "127.0.0.1", 0xD434, 7654), "let go of by its program");
        assertEquals(OptionalInt.empty(), SameUserConnections.ownerOf(TABLE, "127.0.0.1", 0xD439, 7654), "not listed");
        assertEquals(OptionalInt.empty(), SameUserConnections.ownerOf(TABLE, "::1", 0xD431, 7654));
    }

    @Test
    void anIpv4ConnectionMadeWithAnIpv6SocketIsFound() {
        var table = List.of("   0: 0000000000000000FFFF00000100007F:D431 0000000000000000FFFF00000100007F:1DE6 01 00000000:00000000 00:00000000 00000000  1004        0 77 2 0000000000000000 20 4 30 10 -1");

        assertEquals(OptionalInt.of(1004), SameUserConnections.ownerOf(table, "127.0.0.1", 0xD431, 7654));
    }

    /** The kernel's lines about a port, to tell what it listed when the lookup found nothing. */
    private static String listed(int port) {
        var lines = new StringBuilder();
        for (var table : List.of("/proc/net/tcp", "/proc/net/tcp6")) {
            try {
                java.nio.file.Files.readAllLines(java.nio.file.Path.of(table)).stream()
                                   .filter(line -> line.toUpperCase(java.util.Locale.ROOT).contains(":" + String.format("%04X", port) + " "))
                                   .forEach(line -> lines.append('\n').append(table).append(' ').append(line));
            } catch (java.io.IOException e) {
                lines.append('\n').append(table).append(" can't be read");
            }
        }
        return lines.toString();
    }

    @Test
    @EnabledOnOs(OS.LINUX)
    void thisUsersOwnConnectionIsFoundAndLetThrough() throws Exception {
        var vertx = Vertx.vertx();
        try {
            var guard = new SameUserConnections();
            guard.enabled = true;
            var owner = new AtomicReference<OptionalInt>();
            var seen = new AtomicReference<String>();
            var server = vertx.createHttpServer().requestHandler(request -> {
                owner.set(SameUserConnections.ownerOf(request.remoteAddress().hostAddress(), request.remoteAddress().port(), request.localAddress().port()));
                seen.set(request.remoteAddress() + " -> " + request.localAddress() + listed(request.remoteAddress().port()));
                request.response().setStatusCode(guard.allowed(request) ? 200 : 403).end();
            }).listen(0, "127.0.0.1").toCompletionStage().toCompletableFuture().join();
            try (var client = HttpClient.newHttpClient()) {
                var response = client.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + server.actualPort() + "/")).build(), HttpResponse.BodyHandlers.discarding());

                assertEquals(200, response.statusCode());
                assertTrue(owner.get().isPresent(), "the kernel lists the connection with its owner: " + seen.get());
            }
        } finally {
            vertx.close().toCompletionStage().toCompletableFuture().join();
        }
    }
}
