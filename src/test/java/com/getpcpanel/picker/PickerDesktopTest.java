package com.getpcpanel.picker;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.awt.Rectangle;
import java.awt.Robot;
import java.awt.Toolkit;
import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.Writer;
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
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInfo;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import com.getpcpanel.util.os.ProcessHelper;
import com.sun.jna.Function;
import com.sun.jna.Native;
import com.sun.jna.Platform;
import com.sun.jna.Pointer;
import com.sun.jna.platform.win32.User32;
import com.sun.jna.platform.win32.WinDef.HWND;
import com.sun.jna.platform.win32.WinDef.LPARAM;
import com.sun.jna.platform.win32.WinDef.POINT;
import com.sun.jna.platform.win32.WinDef.RECT;
import com.sun.jna.platform.win32.WinDef.WPARAM;

/**
 * Drives a real picker window on the desktop it runs on: the keyboard, a click and Esc, the way a user would, with a
 * screenshot of each step in {@code target/picker-desktop}. Needs a desktop session, so it only runs with
 * {@code -Dpcpanel.pickertest=true}. It starts the picker on the JVM, or the native executable named by
 * {@code -Dpcpanel.picker.exe} with its {@code picker} argument.
 *
 * <p>Input goes through each system's own means: {@code keybd_event}/{@code mouse_event} on Windows, System Events
 * (Accessibility) through {@code osascript} on macOS, {@code xdotool} on Linux.
 */
@EnabledIfSystemProperty(named = "pcpanel.pickertest", matches = "true")
class PickerDesktopTest {
    private static final Path SHOTS = Path.of("target", "picker-desktop");
    private static final Duration ANSWER = Duration.ofSeconds(15);
    private static final List<PickerModel.Item> ITEMS = List.of(
            new PickerModel.Item("Firefox", "Playing", false),
            new PickerModel.Item("Spotify", "Playing", true),
            new PickerModel.Item("Discord", "", false),
            new PickerModel.Item("Steam", "", false));

    private final ProcessHelper processes = new ProcessHelper();
    private final Desktop desktop = Platform.isWindows() ? new WindowsDesktop() : Platform.isMac() ? new MacDesktop() : new LinuxDesktop();
    private Process picker;
    private Writer input;
    private final BlockingQueue<String> answers = new LinkedBlockingQueue<>();
    private String name;
    private String title;
    private Path log;

    @BeforeEach
    void setUp(TestInfo info) throws IOException {
        Files.createDirectories(SHOTS);
        name = info.getTestMethod().orElseThrow().getName();
        title = "Picker test " + name;
        log = SHOTS.resolve(name + ".log");
    }

    @AfterEach
    void tearDown() {
        if (picker != null && picker.isAlive()) {
            ProcessHelper.stop(picker);
        }
    }

    @Test
    void keyboardMovesTheHighlightAndReturnChooses() throws Exception {
        open(1);
        shot("1-open");
        send(PickerProtocol.HIGHLIGHT + " 2");
        Thread.sleep(500);
        shot("2-highlight-from-app");
        desktop.focus(this);
        desktop.key(Key.DOWN);
        await(PickerProtocol.HIGHLIGHT + " 3");
        shot("3-after-down");
        desktop.key(Key.RETURN);
        await(PickerProtocol.CHOSEN + " 3");
        assertExits();
    }

    @Test
    void clickChoosesARow() throws Exception {
        open(0);
        shot("1-open");
        desktop.focus(this);
        desktop.click(this, 2, "Discord");
        await(PickerProtocol.CHOSEN + " 2");
        assertExits();
    }

    @Test
    void escapeCancels() throws Exception {
        open(0);
        desktop.focus(this);
        desktop.key(Key.ESCAPE);
        await(PickerProtocol.CANCEL);
        assertExits();
    }

    @Test
    void closeFromTheAppEndsWithoutAnAnswer() throws Exception {
        open(0);
        shot("1-open");
        send(PickerProtocol.CLOSE);
        assertExits();
        assertTrue(answers.stream().noneMatch(a -> a.startsWith(PickerProtocol.CHOSEN) || a.equals(PickerProtocol.CANCEL)), "answers " + answers);
    }

    private void open(int highlight) throws Exception {
        picker = processes.startInteractive(log.toFile(), command());
        input = new OutputStreamWriter(picker.getOutputStream(), StandardCharsets.UTF_8);
        var reader = new Thread(() -> {
            try (var out = new BufferedReader(new InputStreamReader(picker.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                //noinspection NestedAssignment
                while ((line = out.readLine()) != null) {
                    System.out.println("[" + name + "] picker says: " + line);
                    answers.add(line);
                }
            } catch (IOException e) {
                System.out.println("[" + name + "] stopped reading: " + e);
            }
        }, "picker answers");
        reader.setDaemon(true);
        reader.start();
        var model = new PickerModel(title, "Turn the dial to move, press it to choose. Esc cancels.", ITEMS, highlight);
        for (var line : PickerProtocol.encode(model)) {
            send(line);
        }
        desktop.awaitWindow(this);
        assertTrue(picker.isAlive(), () -> "The picker exited at once (status " + picker.exitValue() + "): " + readLog());
    }

    private String[] command() throws Exception {
        var exe = System.getProperty("pcpanel.picker.exe");
        if (exe != null && !exe.isBlank()) {
            return new String[] { exe, PickerMain.ARG };
        }
        var classPath = new ArrayList<String>();
        for (var type : List.of(PickerMain.class, Native.class, User32.class)) {
            classPath.add(Path.of(type.getProtectionDomain().getCodeSource().getLocation().toURI()).toString());
        }
        var java = Path.of(System.getProperty("java.home"), "bin", Platform.isWindows() ? "java.exe" : "java").toString();
        var command = new ArrayList<>(List.of(java, "--enable-native-access=ALL-UNNAMED"));
        if (Platform.isMac()) {
            command.add("-XstartOnFirstThread");
        }
        command.addAll(List.of("-cp", String.join(File.pathSeparator, classPath), PickerMain.class.getName()));
        return command.toArray(String[]::new);
    }

    private void send(String line) throws IOException {
        input.write(line);
        input.write('\n');
        input.flush();
    }

    private void await(String expected) throws InterruptedException {
        var seen = new ArrayList<String>();
        var deadline = System.nanoTime() + ANSWER.toNanos();
        while (System.nanoTime() < deadline) {
            var line = answers.poll(100, TimeUnit.MILLISECONDS);
            if (line == null) {
                continue;
            }
            seen.add(line);
            if (line.equals(expected)) {
                return;
            }
        }
        shot("timeout");
        fail("Expected '" + expected + "' from the picker, got " + seen + "; picker log: " + readLog());
    }

    private void assertExits() throws InterruptedException {
        assertTrue(picker.waitFor(10, TimeUnit.SECONDS), () -> "The picker did not exit: " + readLog());
        assertEquals(0, picker.exitValue(), this::readLog);
    }

    private String readLog() {
        try {
            return Files.readString(log);
        } catch (IOException e) {
            return "(no log: " + e + ")";
        }
    }

    private void shot(String step) {
        var file = SHOTS.resolve(name + "-" + step + ".png");
        try {
            desktop.screenshot(this, file);
        } catch (Exception e) {
            System.out.println("[" + name + "] no screenshot " + file + ": " + e);
        }
    }

    private ProcessHelper.Result run(String... command) throws IOException, InterruptedException {
        var result = processes.run(Duration.ofSeconds(20), command);
        System.out.println("[" + name + "] " + String.join(" ", command).replace('\n', ' ') + " -> " + result.exitCode() + " " + result.stdout() + " " + result.stderr());
        return result;
    }

    private enum Key {
        DOWN, RETURN, ESCAPE
    }

    private interface Desktop {
        /** Waits until the picker's window is there. */
        default void awaitWindow(PickerDesktopTest test) throws Exception {
            Thread.sleep(3000); // a JVM picker starts slowly
        }

        /** Brings the picker window to the front, so keys reach it. */
        void focus(PickerDesktopTest test) throws Exception;

        void key(Key key) throws Exception;

        void click(PickerDesktopTest test, int row, String label) throws Exception;

        default void screenshot(PickerDesktopTest test, Path file) throws Exception {
            var image = new Robot().createScreenCapture(new Rectangle(Toolkit.getDefaultToolkit().getScreenSize()));
            ImageIO.write(image, "png", file.toFile());
        }
    }

    private static final class WindowsDesktop implements Desktop {
        private static final int VK_MENU = 0x12;
        private static final int KEYEVENTF_EXTENDEDKEY = 1;
        private static final int KEYEVENTF_KEYUP = 2;
        private static final int LB_GETITEMRECT = 0x0198;
        private static final int MOUSEEVENTF_LEFTDOWN = 2;
        private static final int MOUSEEVENTF_LEFTUP = 4;

        @Override
        public void focus(PickerDesktopTest test) throws InterruptedException {
            var window = window(test);
            if (!window.equals(User32.INSTANCE.GetForegroundWindow())) {
                // Windows lets the process that sent the last input bring a window forward. The Alt goes to the
                // window in front now: one that took it after the switch would enter its menu mode and eat the keys.
                keyEvent(VK_MENU, KEYEVENTF_EXTENDEDKEY);
                keyEvent(VK_MENU, KEYEVENTF_EXTENDEDKEY | KEYEVENTF_KEYUP);
                Thread.sleep(300);
                User32.INSTANCE.SetForegroundWindow(window);
                Thread.sleep(300);
            }
            System.out.println("Foreground is the picker: " + window.equals(User32.INSTANCE.GetForegroundWindow())
                    + ", focus thread " + Function.getFunction("user32", "GetWindowThreadProcessId").invokeInt(new Object[] { window, null }));
        }

        @Override
        public void key(Key key) throws InterruptedException {
            var vk = switch (key) {
                case DOWN -> 0x28;
                case RETURN -> 0x0D;
                case ESCAPE -> 0x1B;
            };
            var flags = key == Key.DOWN ? KEYEVENTF_EXTENDEDKEY : 0;
            keyEvent(vk, flags);
            Thread.sleep(50);
            keyEvent(vk, flags | KEYEVENTF_KEYUP);
        }

        @Override
        public void click(PickerDesktopTest test, int row, String label) throws InterruptedException {
            var list = User32.INSTANCE.FindWindowEx(window(test), null, "ListBox", null);
            assertTrue(list != null, "No list box in the picker window");
            var rect = new RECT();
            rect.write();
            User32.INSTANCE.SendMessage(list, LB_GETITEMRECT, new WPARAM(row), new LPARAM(Pointer.nativeValue(rect.getPointer())));
            rect.read();
            var point = new POINT((rect.left + rect.right) / 2, (rect.top + rect.bottom) / 2);
            Function.getFunction("user32", "ClientToScreen").invokeInt(new Object[] { list, point });
            point.read();
            System.out.println("Row " + row + " at " + rect + ", clicking " + point.x + "," + point.y);
            Function.getFunction("user32", "SetCursorPos").invokeInt(new Object[] { point.x, point.y });
            Thread.sleep(100);
            mouseEvent(MOUSEEVENTF_LEFTDOWN);
            Thread.sleep(50);
            mouseEvent(MOUSEEVENTF_LEFTUP);
        }

        private static HWND window(PickerDesktopTest test) {
            var window = User32.INSTANCE.FindWindow(null, test.title);
            assertTrue(window != null, "No window titled " + test.title);
            return window;
        }

        private static void keyEvent(int vk, int flags) {
            Function.getFunction("user32", "keybd_event").invokeVoid(new Object[] { (byte) vk, (byte) 0, flags, Pointer.NULL });
        }

        private static void mouseEvent(int flags) {
            Function.getFunction("user32", "mouse_event").invokeVoid(new Object[] { flags, 0, 0, 0, Pointer.NULL });
        }
    }

    private static final class MacDesktop implements Desktop {
        @Override
        public void awaitWindow(PickerDesktopTest test) throws Exception {
            var windows = "tell application \"System Events\" to count windows of (first process whose unix id is " + test.picker.pid() + ")";
            var deadline = System.nanoTime() + Duration.ofSeconds(60).toNanos();
            while (test.picker.isAlive() && System.nanoTime() < deadline && !test.run("osascript", "-e", windows).stdout().contains("1")) {
                Thread.sleep(200);
            }
        }

        private PickerDesktopTest test;

        @Override
        public void focus(PickerDesktopTest test) throws Exception {
            this.test = test;
            test.run("osascript", "-e", "tell application \"System Events\" to set frontmost of (first process whose unix id is "
                    + test.picker.pid() + ") to true");
            Thread.sleep(300);
        }

        @Override
        public void key(Key key) throws Exception {
            var code = switch (key) {
                case DOWN -> 125;
                case RETURN -> 36;
                case ESCAPE -> 53;
            };
            test.run("osascript", "-e", "tell application \"System Events\" to key code " + code);
        }

        @Override
        public void click(PickerDesktopTest test, int row, String label) throws Exception {
            var script = """
                    on findButton(parentElement, label, depth)
                      tell application "System Events"
                        repeat with c in (UI elements of parentElement)
                          set r to ""
                          set t to ""
                          try
                            set r to (role of c) as text
                          end try
                          try
                            set t to (title of c) as text
                          end try
                          if t is "" or t is "missing value" then
                            try
                              set t to (name of c) as text
                            end try
                          end if
                          set my seen to (my seen) & (depth & r & ":" & t & " ")
                          if r is "AXButton" and t contains label then return c
                          set found to my findButton(c, label, depth & ">")
                          if found is not missing value then return found
                        end repeat
                      end tell
                      return missing value
                    end findButton

                    property seen : ""
                    tell application "System Events"
                      set p to first process whose unix id is %d
                      set w to window 1 of p
                    end tell
                    set b to findButton(w, "%s", "")
                    if b is missing value then return "no button; saw " & seen
                    tell application "System Events" to click b
                    return "clicked"
                    """.formatted(test.picker.pid(), label);
            var result = test.run("osascript", "-e", script);
            assertTrue(result.stdout().stream().anyMatch(l -> l.startsWith("clicked")), "Could not click " + label + ": " + result);
        }

        @Override
        public void screenshot(PickerDesktopTest test, Path file) throws Exception {
            test.run("screencapture", "-x", file.toString());
        }
    }

    private static final class LinuxDesktop implements Desktop {
        @Override
        public void focus(PickerDesktopTest test) throws Exception {
            test.run("xdotool", "search", "--sync", "--name", test.title, "windowfocus", "--sync");
        }

        @Override
        public void key(Key key) throws Exception {
            var name = switch (key) {
                case DOWN -> "Down";
                case RETURN -> "Return";
                case ESCAPE -> "Escape";
            };
            new ProcessHelper().run(Duration.ofSeconds(10), "xdotool", "key", name);
        }

        @Override
        public void click(PickerDesktopTest test, int row, String label) {
            Assumptions.abort("Rows of a GTK list cannot be located from outside it");
        }
    }
}
