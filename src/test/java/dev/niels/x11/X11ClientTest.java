package dev.niels.x11;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class X11ClientTest {
    private static final byte[] KEY = { 1, 2, 3, 4, 5 };
    private static final Duration TIMEOUT = Duration.ofMinutes(1);

    private Path dir;
    private FakeXServer server;

    @BeforeEach
    void setUp() throws IOException {
        dir = Files.createTempDirectory("x"); // short: a socket's path may be about 100 characters
        server = new FakeXServer(dir.resolve("X0"), KEY, List.of(new X11Monitor(0, 0, 800, 600, false), new X11Monitor(800, 40, 1920, 1080, true)));
    }

    @AfterEach
    void tearDown() throws IOException {
        server.close();
        Files.deleteIfExists(dir.resolve("X0"));
        Files.delete(dir);
    }

    private X11Client connect() throws X11Exception {
        return X11Client.connect(dir.resolve("X0"), List.of(new byte[] { 9 }, KEY), TIMEOUT);
    }

    @Test
    void triesEachKeyUntilOneFits() throws X11Exception {
        try (var client = connect()) {
            assertTrue(client.isOpen());
        }
    }

    @Test
    void saysWhyItWasRefused() {
        var refused = assertThrows(X11Exception.class, () -> X11Client.connect(dir.resolve("X0"), List.of(new byte[0]), TIMEOUT));
        assertTrue(refused.getMessage().endsWith("No key"), refused.getMessage());
    }

    @Test
    void tellsTheMonitors() throws X11Exception {
        try (var client = connect()) {
            assertEquals(List.of(new X11Monitor(0, 0, 800, 600, false), new X11Monitor(800, 40, 1920, 1080, true)), client.monitors());
        }
    }

    @Test
    void theWindowIsItsOwnBossAndTakesNoClicks() throws X11Exception {
        try (var client = connect()) {
            client.createPictureWindow("test");
            client.monitors(); // the server has seen all before it once it answers

            var create = server.requests(1).getFirst();
            assertEquals(32, create.get(1), "depth");
            assertEquals(FakeXServer.ALPHA_VISUAL, create.getInt(24));
            assertEquals(1, create.getInt(40), "override-redirect");
            var shape = server.shapeRequests().getFirst();
            assertEquals(2, shape.get(5), "the input area");
            assertEquals(16, shape.capacity(), "of no rectangles");
        }
    }

    @Test
    void aPictureLargerThanARequestIsSentInParts() throws X11Exception {
        var pixels = new int[50 * 60];
        for (var i = 0; i < pixels.length; i++) {
            pixels[i] = 0x80000000 | i;
        }
        try (var client = connect()) {
            client.createPictureWindow("test").show(pixels, 50, 60, -5, 7);
            client.monitors();
        }

        var place = server.requests(12).getFirst();
        assertEquals(-5, place.getInt(12));
        assertEquals(7, place.getInt(16));
        assertArrayEquals(pixels, drawn(50, 60));
        assertTrue(server.requests(72).size() > 1);
    }

    /** What the picture requests put in the window together. */
    private int[] drawn(int width, int height) {
        var out = new int[width * height];
        for (var part : server.requests(72)) {
            assertTrue(part.capacity() <= FakeXServer.MAX_REQUEST_BYTES);
            var top = part.getShort(18);
            part.slice(24, part.capacity() - 24).order(part.order()).asIntBuffer().get(out, top * width, part.getShort(14) * width);
        }
        return out;
    }

    @Test
    void drawsAgainWhatTheServerLost() throws IOException {
        try (var client = connect()) {
            var window = client.createPictureWindow("test");
            window.show(new int[1], 1, 1, 0, 0);
            window.refresh();
            client.monitors();
            assertEquals(1, server.requests(72).size(), "nothing was lost yet");

            server.expose(server.requests(1).getFirst().getInt(4));
            client.monitors(); // its answer comes after the event
            window.refresh();
            client.monitors();
            assertEquals(2, server.requests(72).size());
        }
    }

    @Test
    void aServerThatWentAwayClosesTheClient() throws IOException {
        try (var client = connect()) {
            server.dropClient();
            assertThrows(X11Exception.class, client::monitors);
            assertFalse(client.isOpen());
        }
    }

    @Test
    void knowsLocalDisplays() {
        assertTrue(X11Client.isLocal(":0"));
        assertTrue(X11Client.isLocal(":99.0"));
        assertFalse(X11Client.isLocal("localhost:10.0"));
        assertFalse(X11Client.isLocal(""));
        assertFalse(X11Client.isLocal(null));
    }

    @Test
    void readsTheKeysOfADisplay() {
        var file = ByteBuffer.allocate(200);
        entry(file, "0", new byte[] { 1 });
        entry(file, "1", new byte[] { 2 });
        entry(file, "", new byte[] { 3 });
        file.putShort((short) 1).putShort((short) 50); // cut off
        var keys = XAuthority.cookies(Arrays.copyOf(file.array(), file.position()), 0);
        assertEquals(2, keys.size());
        assertArrayEquals(new byte[] { 1 }, keys.get(0));
        assertArrayEquals(new byte[] { 3 }, keys.get(1), "an entry without a number is for every display");
    }

    private static void entry(ByteBuffer file, String display, byte[] key) {
        file.putShort((short) 256);
        for (var field : new byte[][] { "host".getBytes(StandardCharsets.US_ASCII), display.getBytes(StandardCharsets.US_ASCII), XAuthority.COOKIE.getBytes(StandardCharsets.US_ASCII), key }) {
            file.putShort((short) field.length).put(field);
        }
    }
}
