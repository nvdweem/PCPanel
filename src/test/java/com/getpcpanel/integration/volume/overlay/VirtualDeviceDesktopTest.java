package com.getpcpanel.integration.volume.overlay;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Rectangle;
import java.awt.Robot;
import java.awt.Toolkit;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import javax.imageio.ImageIO;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import com.getpcpanel.integration.volume.overlay.PointerWindow.Point;
import com.getpcpanel.profile.Save;
import com.getpcpanel.util.os.ProcessHelper;
import com.sun.jna.Function;
import com.sun.jna.Platform;
import com.sun.jna.Pointer;

/**
 * Uses the real window of a virtual device with the system's own mouse: a press, a drag that ends outside the window, the wheel over
 * a window that isn't in front, the right button, dragging the window and its cross, and that the program in front stays in front. It takes over the mouse, so it only
 * runs with {@code -Dpcpanel.virtualdevicetest=true}; Linux needs an X server and xdotool, macOS the Accessibility and Screen Recording permissions.
 * The screenshots stay in {@code target/virtual-device-desktop}.
 */
@EnabledIfSystemProperty(named = "pcpanel.virtualdevicetest", matches = "true")
class VirtualDeviceDesktopTest {
    private static final Path SHOTS = Path.of("target", "virtual-device-desktop");

    private final ProcessHelper processes = new ProcessHelper();
    private final BlockingQueue<String> told = new LinkedBlockingQueue<>();
    private final Mouse mouse = Platform.isWindows() ? new WindowsMouse() : Platform.isMac() ? new MacMouse() : new LinuxMouse();
    private Process app;
    private Process other;
    private Point at;
    private VirtualDevicePicture picture;
    private float perPixel;

    @BeforeEach
    void start() throws Exception {
        told.clear();
        Files.createDirectories(SHOTS);
        startOther();
        mouse.to(500, 400);
        var classPath = System.getProperty("surefire.test.class.path", System.getProperty("java.class.path"));
        app = processes.startInteractive(SHOTS.resolve("app.log").toFile(), Path.of(System.getProperty("java.home"), "bin", Platform.isWindows() ? "java.exe" : "java").toString(),
                "--enable-native-access=ALL-UNNAMED", "-cp", classPath, VirtualDeviceApp.class.getName(), SHOTS.toString());
        var out = new BufferedReader(new InputStreamReader(app.getInputStream(), StandardCharsets.UTF_8));
        var reader = new Thread(() -> out.lines().forEach(line -> {
            System.out.println("app: " + line);
            told.add(line);
        }), "what the app tells");
        reader.setDaemon(true);
        reader.start();
        Thread.sleep(3000); // macOS' event loop has to be there
        open("mouse");
    }

    @AfterEach
    void stop() throws Exception {
        if (app != null) {
            ProcessHelper.stop(app);
        }
        if (other != null) {
            ProcessHelper.stop(other);
        }
        if (Platform.isMac()) {
            run("killall", "TextEdit");
        }
    }

    /** Something else to be in front. */
    private void startOther() throws Exception {
        if (Platform.isWindows()) {
            other = processes.startInteractive(SHOTS.resolve("notepad.log").toFile(), Path.of(System.getenv("SystemRoot"), "System32", "charmap.exe").toString());
        } else if (Platform.isMac()) {
            run("open", "-F", "-a", "TextEdit", Path.of("README.md").toAbsolutePath().toString());
        } else {
            other = processes.startInteractive(SHOTS.resolve("xterm.log").toFile(), "xterm", "-geometry", "120x50+0+0");
        }
        Thread.sleep(5000);
        if (Platform.isMac()) {
            run("osascript", "-e", "tell application \"System Events\" to set frontmost of process \"TextEdit\" to true");
            Thread.sleep(500);
        }
        if (Platform.isLinux()) {
            run("xdotool", "search", "--sync", "--class", "xterm", "windowfocus");
        }
    }

    private void open(String place) throws Exception {
        send("open " + place);
        var scales = next("scale").split(" ");
        perPixel = 1 / (Float.parseFloat(scales[2]) / Float.parseFloat(scales[1]));
        picture = new VirtualDevicePicture("Desk mixer", VirtualDeviceApp.template(), OverlayColors.ofControls(new Save()), "Segoe UI", 1, Float.parseFloat(scales[2]),
                new OverlayPlace.Rect(0, 0, 100_000, 100_000));
        place(next("at"));
    }

    private void place(String line) {
        at = new Point(Integer.parseInt(line.split(" ")[1]), Integer.parseInt(line.split(" ")[2]));
    }

    @Test
    void isUsedWithTheMouseAndLeavesTheFocusAlone() throws Exception {
        var front = mouse.front();
        System.out.println("in front: " + front);
        shot("open");

        var mute = control("mute");
        mouse.to(mute.x(), mute.y());
        mouse.down();
        assertEquals("mute press", next("mute"));
        Thread.sleep(200);
        mouse.up();
        assertEquals("mute release", next("mute"));
        assertEquals(front, mouse.front(), "a click leaves the focus");

        var fader = control("fader");
        mouse.to(fader.x(), fader.y());
        mouse.down();
        assertEquals("fader grab", next("fader"));
        send("frames");
        next("frames");
        var began = System.nanoTime();
        var way = new ArrayList<Point>();
        for (var i = 1; i <= 300; i++) { // up and down, and out of the window to the left
            way.add(new Point(Math.max(fader.x() - i * 2, 2), fader.y() - (int) (100 * Math.sin(i / 10d))));
        }
        mouse.along(way);
        send("frames");
        var drawn = Integer.parseInt(next("frames").split(" ")[1]);
        var millis = (System.nanoTime() - began) / 1_000_000;
        System.out.println("drew " + drawn + " pictures in " + millis + " ms: " + drawn * 1000L / millis + " a second");
        assertTrue(drawn >= 10, "is drawn along the way, however slow the machine: " + drawn + " in " + millis + " ms");
        shot("dragged");
        mouse.up();
        assertEquals("fader letGo", last("fader", "letGo"));
        mouse.to(fader.x(), fader.y() + 60);
        Thread.sleep(300);
        assertTrue(told.stream().noneMatch(line -> line.startsWith("fader")), "let go once: " + told);

        mouse.scroll(1);
        assertTrue(next("fader").startsWith("fader move "));
        assertEquals(front, mouse.front(), "the wheel leaves the focus");

        mouse.to(mute.x(), mute.y());
        mouse.rightClick();
        assertEquals("mute opens", next("mute"));
        assertEquals(front, mouse.front(), "the right button leaves the focus");

        var before = at;
        mouse.to(before.x() + 100, before.y() + 10);
        mouse.down();
        for (var i = 1; i <= 20; i++) {
            mouse.to(before.x() + 100 - i * 2, before.y() + 10 - i);
            Thread.sleep(10);
        }
        Thread.sleep(300);
        mouse.up();
        Thread.sleep(300);
        for (var line = told.poll(); line != null; line = told.poll()) {
            if (line.startsWith("at ")) {
                place(line);
            }
        }
        assertEquals(before.x() - 40, at.x(), 1, "moved along");
        assertEquals(before.y() - 20, at.y(), 1, "moved along");
        shot("moved");
        var moved = at;

        send("size");
        var opened = next("size").split(" "); // on a low screen less than its usual size
        var corner = new Point(at.x() + Integer.parseInt(opened[1]) - 9, at.y() + Integer.parseInt(opened[2]) - 9);
        mouse.to(corner.x(), corner.y());
        mouse.down();
        for (var i = 1; i <= 20; i++) {
            mouse.to(corner.x() - i * 5, corner.y() - i * 5);
            Thread.sleep(10);
        }
        Thread.sleep(300);
        shot("smaller");
        send("size");
        var smaller = next("size").split(" ");
        assertEquals(Integer.parseInt(opened[1]) - 100, Integer.parseInt(smaller[1]), 40, "follows its corner");
        for (var i = 20; i >= 0; i--) {
            mouse.to(corner.x() - i * 5, corner.y() - i * 5);
            Thread.sleep(10);
        }
        mouse.up();
        Thread.sleep(300);
        send("size");
        assertEquals(Integer.parseInt(opened[1]), Integer.parseInt(next("size").split(" ")[1]), 2, "and back");
        assertEquals(front, mouse.front(), "changing its size leaves the focus");

        mouse.to(at.x() + Math.round(picture.width() * perPixel) - 14, at.y() + 14);
        mouse.down();
        mouse.up();
        next("closed");
        Thread.sleep(500);
        shot("closed");
        assertEquals(front, mouse.front(), "closing leaves the focus");

        send("frames");
        next("frames");
        open("last");
        assertEquals(moved.x(), at.x(), 2, "opens where it was left");
        assertEquals(moved.y(), at.y(), 2, "opens where it was left");
    }

    /** The middle of a control on the screen. */
    private Point control(String id) {
        var left = Integer.MAX_VALUE;
        var top = Integer.MAX_VALUE;
        var right = 0;
        var bottom = 0;
        for (var y = 0; y < picture.height(); y += 2) {
            for (var x = 0; x < picture.width(); x += 2) {
                var control = picture.at(x, y).control();
                if (control != null && control.id().equals(id)) {
                    left = Math.min(left, x);
                    top = Math.min(top, y);
                    right = Math.max(right, x);
                    bottom = Math.max(bottom, y);
                }
            }
        }
        return new Point(at.x() + Math.round((left + right) / 2f * perPixel), at.y() + Math.round((top + bottom) / 2f * perPixel));
    }

    private void send(String line) throws IOException {
        app.getOutputStream().write((line + "\n").getBytes(StandardCharsets.UTF_8));
        app.getOutputStream().flush();
    }

    /** The next thing told that starts with this. */
    private String next(String start) throws Exception {
        var deadline = System.nanoTime() + Duration.ofSeconds(90).toNanos(); // only when something is wrong: a slow machine takes its time to start
        while (System.nanoTime() < deadline) {
            var line = told.poll(100, TimeUnit.MILLISECONDS);
            if (line != null && line.startsWith(start)) {
                return line;
            }
        }
        shot("waited in vain for " + start);
        throw new AssertionError("waited in vain for " + start + "; app log: " + Files.readString(SHOTS.resolve("app.log")));
    }

    private String last(String start, String end) throws Exception {
        String line;
        do {
            line = next(start);
        } while (!line.endsWith(end));
        return line;
    }

    private void shot(String name) throws Exception {
        var file = SHOTS.resolve(name + ".png");
        if (Platform.isMac()) {
            run("screencapture", "-x", file.toString());
        } else {
            ImageIO.write(new Robot().createScreenCapture(new Rectangle(Toolkit.getDefaultToolkit().getScreenSize())), "png", file.toFile());
        }
    }

    private String run(String... command) throws IOException, InterruptedException {
        return String.join("\n", processes.run(Duration.ofSeconds(20), command).stdout()).strip();
    }

    private interface Mouse {
        void to(int x, int y) throws Exception;

        /** Along these places, a few milliseconds each. */
        default void along(List<Point> way) throws Exception {
            for (var place : way) {
                to(place.x(), place.y());
                Thread.sleep(4);
            }
        }

        void down() throws Exception;

        void up() throws Exception;

        void rightClick() throws Exception;

        void scroll(int notches) throws Exception;

        /** What is in front. */
        String front() throws Exception;
    }

    private static final class WindowsMouse implements Mouse {
        @Override
        public void to(int x, int y) {
            Function.getFunction("user32", "SetCursorPos").invokeInt(new Object[] { x, y });
        }

        @Override
        public void down() {
            event(0x02, 0);
        }

        @Override
        public void up() {
            event(0x04, 0);
        }

        @Override
        public void rightClick() {
            event(0x08, 0);
            event(0x10, 0);
        }

        @Override
        public void scroll(int notches) {
            event(0x0800, notches * 120);
        }

        @Override
        public String front() {
            return String.valueOf(Function.getFunction("user32", "GetForegroundWindow").invokePointer(new Object[0]));
        }

        private static void event(int flags, int data) {
            Function.getFunction("user32", "mouse_event").invokeVoid(new Object[] { flags, 0, 0, data, Pointer.NULL });
        }
    }

    private final class LinuxMouse implements Mouse {
        @Override
        public void to(int x, int y) throws Exception {
            run("xdotool", "mousemove", String.valueOf(x), String.valueOf(y));
        }

        /** In one run, as starting xdotool takes longer than a step. */
        @Override
        public void along(List<Point> way) throws Exception {
            var command = new ArrayList<>(List.of("xdotool"));
            way.forEach(place -> command.addAll(List.of("mousemove", String.valueOf(place.x()), String.valueOf(place.y()), "sleep", "0.004")));
            run(command.toArray(String[]::new));
        }

        @Override
        public void down() throws Exception {
            run("xdotool", "mousedown", "1");
        }

        @Override
        public void up() throws Exception {
            run("xdotool", "mouseup", "1");
        }

        @Override
        public void rightClick() throws Exception {
            run("xdotool", "click", "3");
        }

        @Override
        public void scroll(int notches) throws Exception {
            run("xdotool", "click", notches > 0 ? "4" : "5");
        }

        @Override
        public String front() throws Exception {
            return run("xdotool", "getwindowfocus");
        }
    }

    private final class MacMouse implements Mouse {
        private int x;
        private int y;
        private boolean down;

        @Override
        public void to(int x, int y) {
            this.x = x;
            this.y = y;
            button(down ? 6 : 5, 0);
        }

        @Override
        public void down() {
            down = true;
            button(1, 0);
        }

        @Override
        public void up() {
            down = false;
            button(2, 0);
        }

        @Override
        public void rightClick() {
            button(3, 1);
            button(4, 1);
        }

        @Override
        public void scroll(int notches) {
            post(Function.getFunction("CoreGraphics", "CGEventCreateScrollWheelEvent2").invokePointer(new Object[] { null, 1, 1, notches, 0, 0 }));
        }

        @Override
        public String front() throws Exception {
            return run("osascript", "-e", "tell application \"System Events\" to get name of first process whose frontmost is true");
        }

        private void button(int type, int button) {
            post(Function.getFunction("CoreGraphics", "CGEventCreateMouseEvent").invokePointer(new Object[] { null, type, (double) x, (double) y, button }));
        }

        private static void post(Pointer event) {
            Function.getFunction("CoreGraphics", "CGEventPost").invokeVoid(new Object[] { 0, event });
            Function.getFunction("CoreFoundation", "CFRelease").invokeVoid(new Object[] { event });
        }
    }

}
