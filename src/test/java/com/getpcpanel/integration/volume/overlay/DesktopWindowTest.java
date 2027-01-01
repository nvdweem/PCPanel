package com.getpcpanel.integration.volume.overlay;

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

import com.getpcpanel.integration.volume.overlay.PointerWindow.Point;
import com.getpcpanel.util.os.ProcessHelper;
import com.sun.jna.Function;
import com.sun.jna.Platform;
import com.sun.jna.Pointer;

/**
 * For tests that use a real {@link PointerWindow} with the system's own mouse. The window is in a program of its own, which is told what
 * to do line by line and tells what happens the same way; another program is in front of it. Linux needs an X server without a desktop (run it without XDG_CURRENT_DESKTOP), xdotool and
 * xterm, macOS the Accessibility and Screen Recording permissions.
 */
abstract class DesktopWindowTest {
    private final Path shots;
    private final Class<?> program;
    final ProcessHelper processes = new ProcessHelper();
    final BlockingQueue<String> told = new LinkedBlockingQueue<>();
    final Mouse mouse = Platform.isWindows() ? new WindowsMouse() : Platform.isMac() ? new MacMouse() : new LinuxMouse();
    Process app;
    Process other;

    DesktopWindowTest(Path shots, Class<?> program) {
        this.shots = shots;
        this.program = program;
    }

    @BeforeEach
    void start() throws Exception {
        told.clear();
        Files.createDirectories(shots);
        startOther();
        mouse.to(500, 400);
        var classPath = System.getProperty("surefire.test.class.path", System.getProperty("java.class.path"));
        app = processes.startInteractive(shots.resolve("app.log").toFile(), Path.of(System.getProperty("java.home"), "bin", Platform.isWindows() ? "java.exe" : "java").toString(),
                "--enable-native-access=ALL-UNNAMED", "-cp", classPath, program.getName(), shots.toString());
        var out = new BufferedReader(new InputStreamReader(app.getInputStream(), StandardCharsets.UTF_8));
        var reader = new Thread(() -> out.lines().forEach(line -> {
            System.out.println("app: " + line);
            told.add(line);
        }), "what the app tells");
        reader.setDaemon(true);
        reader.start();
        Thread.sleep(3000); // macOS' event loop has to be there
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
            other = processes.startInteractive(shots.resolve("notepad.log").toFile(), Path.of(System.getenv("SystemRoot"), "System32", "charmap.exe").toString());
        } else if (Platform.isMac()) {
            run("open", "-F", "-a", "TextEdit", Path.of("README.md").toAbsolutePath().toString());
        } else {
            other = processes.startInteractive(shots.resolve("xterm.log").toFile(), "xterm", "-geometry", "120x50+0+0");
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

    void send(String line) throws IOException {
        app.getOutputStream().write((line + "\n").getBytes(StandardCharsets.UTF_8));
        app.getOutputStream().flush();
    }

    /** The next thing told that starts with this. */
    String next(String start) throws Exception {
        var deadline = System.nanoTime() + Duration.ofSeconds(90).toNanos(); // only when something is wrong: a slow machine takes its time to start
        while (System.nanoTime() < deadline) {
            var line = told.poll(100, TimeUnit.MILLISECONDS);
            if (line != null && line.startsWith(start)) {
                return line;
            }
        }
        shot("waited in vain for " + start);
        throw new AssertionError("waited in vain for " + start + "; app log: " + Files.readString(shots.resolve("app.log")));
    }

    String last(String start, String end) throws Exception {
        String line;
        do {
            line = next(start);
        } while (!line.endsWith(end));
        return line;
    }

    void shot(String name) throws Exception {
        var file = shots.resolve(name + ".png");
        if (Platform.isMac()) {
            run("screencapture", "-x", file.toString());
        } else {
            ImageIO.write(new Robot().createScreenCapture(new Rectangle(Toolkit.getDefaultToolkit().getScreenSize())), "png", file.toFile());
        }
    }

    String run(String... command) throws IOException, InterruptedException {
        return String.join("\n", processes.run(Duration.ofSeconds(20), command).stdout()).strip();
    }

    interface Mouse {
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

    static final class WindowsMouse implements Mouse {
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

    final class LinuxMouse implements Mouse {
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

    final class MacMouse implements Mouse {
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
