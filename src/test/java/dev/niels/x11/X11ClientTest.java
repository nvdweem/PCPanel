package dev.niels.x11;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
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
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class X11ClientTest {
    private static final byte[] KEY = { 1, 2, 3, 4, 5 };
    private static final Duration TIMEOUT = Duration.ofMinutes(1);

    private static final X11Monitor FIRST = new X11Monitor("DP-1", 0, 0, 800, 600, false);
    private static final X11Monitor SECOND = new X11Monitor("HDMI-1", 800, 40, 1920, 1080, true);

    private Path dir;
    private FakeXServer server;

    @BeforeEach
    void setUp() throws IOException {
        dir = Files.createTempDirectory("x"); // short: a socket's path may be about 100 characters
        server = new FakeXServer(dir.resolve("X0"), KEY, List.of(FIRST, SECOND));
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
    void tellsWhatIsHeldAndWhetherAnythingElseIs() throws X11Exception {
        try (var client = connect()) {
            var keys = client.keyState();
            server.pointerState = X11KeyGrabs.CONTROL | X11KeyGrabs.SUPER | 2; // and Caps Lock
            server.keysDown = Set.of(FakeXServer.CONTROL_KEY);
            assertEquals(X11KeyGrabs.CONTROL | X11KeyGrabs.SUPER, keys.modifiers());
            assertFalse(keys.otherDown());
            server.keysDown = Set.of(FakeXServer.CONTROL_KEY, 45);
            assertTrue(keys.otherDown());
            server.keysDown = Set.of();
            server.pointerState = 0x100;
            assertTrue(keys.otherDown());
        }
    }

    @Test
    void takesKeysWhateverTheLocksAre() throws Exception {
        try (var client = connect()) {
            var told = new LinkedBlockingQueue<String>();
            var grabs = client.keyGrabs((pressed, keycode, modifiers) -> told.add(pressed + " " + keycode + " " + modifiers));
            assertEquals(45, grabs.keycode('k'));
            assertEquals(0, grabs.keycode('q'));
            assertTrue(grabs.grab(45, X11KeyGrabs.CONTROL | X11KeyGrabs.ALT));
            assertEquals(List.of(12, 14, 28, 30), server.requests(33).stream().map(request -> (int) request.getShort(8)).toList());

            server.key(2, 45, 12 | 16);
            server.key(3, 45, 12 | 16);
            assertEquals("true 45 12", told.poll(TIMEOUT.toSeconds(), TimeUnit.SECONDS));
            assertEquals("false 45 12", told.poll(TIMEOUT.toSeconds(), TimeUnit.SECONDS));
        }
    }

    @Test
    void saysWhenAnotherProgramHasTheKeys() throws X11Exception {
        try (var client = connect()) {
            var grabs = client.keyGrabs((pressed, keycode, modifiers) -> { });
            server.taken.add(45);
            assertFalse(grabs.grab(45, X11KeyGrabs.CONTROL));
            assertTrue(grabs.grab(46, X11KeyGrabs.CONTROL));
            assertEquals(4, server.requests(34).size(), "nothing half taken is kept");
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
            assertEquals(List.of(FIRST, SECOND), client.monitors());
        }
    }

    @Test
    void tellsTheDesktopsScaling() throws X11Exception {
        try (var client = connect()) {
            assertEquals(1, client.scale(), "nobody tells");
            server.properties.put("RESOURCE_MANAGER", "Xcursor.size:\t24\nXft.dpi:\t120\nXft.hinting:\t1\n");
            assertEquals(1.25f, client.scale());
            server.properties.put("RESOURCE_MANAGER", "Xft.dpi:\tnone\n");
            assertEquals(1, client.scale());
        }
    }

    private X11Monitor freeOf(X11Monitor monitor) throws X11Exception {
        try (var client = connect()) {
            return client.freeOfPanels(monitor);
        }
    }

    @Test
    void aMonitorIsFreeWhenNobodyTellsOfPanels() throws X11Exception {
        assertEquals(SECOND, freeOf(SECOND));
        server.properties.put("_NET_WORKAREA", new int[0]);
        assertEquals(SECOND, freeOf(SECOND));
        server.properties.put("_NET_WORKAREA", new int[] { 5000, 0, 100, 100 });
        assertEquals(SECOND, freeOf(SECOND), "an area elsewhere says nothing about this monitor");
    }

    @Test
    void theFreePartIsThatOfTheCurrentDesktopOnTheMonitor() throws X11Exception {
        server.properties.put("_NET_CURRENT_DESKTOP", new int[] { 1 });
        server.properties.put("_NET_WORKAREA", new int[] { 0, 0, 2720, 1120, 0, 70, 2720, 1000 });
        assertEquals(new X11Monitor("HDMI-1", 800, 70, 1920, 1000, true), freeOf(SECOND));
        assertEquals(new X11Monitor("DP-1", 0, 70, 800, 530, false), freeOf(FIRST));
    }

    @Test
    void theFreePartOfEachMonitorCountsBeforeThatOfAllTogether() throws X11Exception {
        server.properties.put("_NET_WORKAREA", new int[] { 0, 0, 2720, 1120 });
        server.properties.put("_GTK_WORKAREAS_D0", new int[] { 0, 0, 800, 600, 800, 72, 1920, 1048 });
        assertEquals(new X11Monitor("HDMI-1", 800, 72, 1920, 1048, true), freeOf(SECOND));
        assertEquals(FIRST, freeOf(FIRST));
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
    void onlyTakesTheMouseWhenAskedTo() throws IOException {
        try (var client = connect()) {
            var window = client.createPictureWindow("test");
            client.monitors(); // the server has seen all before it once it answers
            var id = server.requests(1).getFirst().getInt(4);
            window.takePointer(true);
            window.show(new int[6], 3, 2, 0, 0);
            client.monitors();
            var shape = server.shapeRequests().getLast();
            assertEquals(24, shape.capacity(), "one rectangle");
            assertEquals(3, shape.getShort(20));
            assertEquals(2, shape.getShort(22));
            assertNull(window.pointer());

            server.mouse(7, id, 1, 1);
            server.mouse(6, id, 2, 1);
            client.monitors(); // its answer comes after the events
            assertEquals(new X11PictureWindow.Pointer(2, 1, false), window.pointer());
            server.mouse(4, id, 2, 0);
            client.monitors();
            assertEquals(new X11PictureWindow.Pointer(2, 0, true), window.pointer());
            assertEquals(new X11PictureWindow.Pointer(2, 0, false), window.pointer(), "told once");
            server.mouse(8, id, 0, 0);
            client.monitors();
            assertNull(window.pointer());

            window.takePointer(false);
            window.show(new int[6], 3, 2, 0, 0);
            client.monitors();
            assertEquals(16, server.shapeRequests().getLast().capacity(), "of no rectangles");
        }
    }

    @Test
    void aCoverTakesTheMouseAroundItsHoles() throws X11Exception {
        try (var client = connect()) {
            var cover = client.createPictureWindow("PCPanel");
            cover.cover(-100, 0, 500, 400, List.of(new int[] { 20, 30, 40, 50 }));
            client.monitors(); // the server has had it all by now
            var hole = server.shapeRequests().getLast();
            assertEquals(3, hole.get(4), "taken out of it");
            assertEquals(24, hole.limit());
            assertEquals(120, hole.getShort(16), "measured from the window");
            assertEquals(30, hole.getShort(18));
            assertEquals(40, hole.getShort(20));
            assertEquals(50, hole.getShort(22));
        }
    }

    @Test
    void tellsAllTheMouseDoesOnTheWindow() throws IOException {
        try (var client = connect()) {
            var window = client.createPictureWindow("test");
            var told = new CopyOnWriteArrayList<X11PictureWindow.MouseEvent>();
            window.onMouse(told::add);
            client.monitors();
            var id = server.requests(1).getFirst().getInt(4);
            server.mouse(7, id, 0, 5, 5, false); // coming is nothing it does
            server.mouse(4, id, 1, -10, 20, false);
            server.mouse(6, id, 0, -30, 25, true);
            server.mouse(5, id, 1, -30, 25, true);
            client.monitors();
            assertEquals(List.of(new X11PictureWindow.MouseEvent(1, true, -10, 20, false), new X11PictureWindow.MouseEvent(0, false, -30, 25, true),
                    new X11PictureWindow.MouseEvent(1, false, -30, 25, true)), told);
        }
    }

    @Test
    void sendsOnlyWhatChangedOfAPicture() throws X11Exception {
        try (var client = connect()) {
            var window = client.createPictureWindow("test");
            window.show(new int[40], 4, 10, 0, 0);
            window.update(new int[40], 6, 2);
            window.move(-7, 8);
            client.monitors();
            var changed = server.requests(72).getLast();
            assertEquals(2, changed.getShort(14), "rows");
            assertEquals(6, changed.getShort(18), "from this one");
            var moved = server.requests(12).getLast();
            assertEquals(3, moved.getInt(8), "only its place");
            assertEquals(-7, moved.getInt(12));
            assertEquals(8, moved.getInt(16));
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
