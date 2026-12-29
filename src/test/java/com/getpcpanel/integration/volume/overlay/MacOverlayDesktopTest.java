package com.getpcpanel.integration.volume.overlay;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicReference;

import javax.annotation.Nullable;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.getpcpanel.util.image.PngDecoder;
import com.getpcpanel.util.os.ProcessHelper;
import com.sun.jna.Function;

/**
 * Shows the real overlay on the Mac's desktop, over TextEdit, and looks at the screen: that it is there, over a full-screen
 * app too, clear of the menu bar and the Dock, that a click and the focus go to the app under it, and that it goes away. Needs a desktop and the Accessibility
 * and Screen Recording permissions, so it only runs with {@code -Dpcpanel.overlaytest=true}. The screenshots stay in
 * {@code target/overlay-desktop}.
 */
@EnabledOnOs(OS.MAC)
@EnabledIfSystemProperty(named = "pcpanel.overlaytest", matches = "true")
class MacOverlayDesktopTest {
    private static final int MAGENTA = 0xFFFF00FF;
    private static final int MOUSE_DOWN = 1;
    private static final int MOUSE_UP = 2;
    private static final int MOUSE_MOVED = 5;

    private final ProcessHelper processes = new ProcessHelper();
    private Path shots;
    private Process app;
    private int screenWidth;
    private int screenHeight;

    private void start(boolean mainOnFirstThread) throws Exception {
        shots = Path.of("target", "overlay-desktop", mainOnFirstThread ? "main on the first thread" : "main on another thread");
        Files.createDirectories(shots);
        var classPath = System.getProperty("surefire.test.class.path", System.getProperty("java.class.path"));
        app = processes.startInteractive(shots.resolve("app.log").toFile(), Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "--enable-native-access=ALL-UNNAMED", mainOnFirstThread ? "-XstartOnFirstThread" : "-Xshare:auto", "-cp", classPath, MacOverlayApp.class.getName());
        var display = Function.getFunction("CoreGraphics", "CGMainDisplayID").invokeInt(new Object[0]);
        screenWidth = (int) Function.getFunction("CoreGraphics", "CGDisplayPixelsWide").invokeLong(new Object[] { display });
        screenHeight = (int) Function.getFunction("CoreGraphics", "CGDisplayPixelsHigh").invokeLong(new Object[] { display });

        var file = shots.resolve("under the overlay.txt");
        Files.writeString(file, "under the overlay\n".repeat(80));
        run("open", "-F", "-a", "TextEdit", file.toAbsolutePath().toString());
        await("TextEdit's window", () -> script("tell application \"System Events\" to tell process \"TextEdit\" to count windows").equals("1"));
        textEdit("set position of window 1 to {40, 40}");
        textEdit("set size of window 1 to {" + (screenWidth - 80) + ", " + (screenHeight - 140) + "}");
    }

    @AfterEach
    void stop() throws Exception {
        if (app != null) {
            ProcessHelper.stop(app);
        }
        textEdit("set value of attribute \"AXFullScreen\" of window 1 to false");
        run("killall", "TextEdit");
        await("TextEdit to end", () -> processes.run(Duration.ofSeconds(20), "pgrep", "-x", "TextEdit").exitCode() != 0); // macOS opens nothing in an app that is ending
    }

    /** The JVM without {@code -XstartOnFirstThread} runs {@code main} on another thread, as a native image of Liberica NIK does. */
    @ParameterizedTest
    @ValueSource(booleans = { true, false })
    void showsAboveEverythingWithoutGettingInTheWay(boolean mainOnFirstThread) throws Exception {
        start(mainOnFirstThread);
        front("TextEdit");
        var place = show("over a window", OverlayPosition.middleMiddle);
        assertEquals(screenWidth / 2, place.x() + place.width() / 2, 1, "in the middle");
        assertEquals("TextEdit", front(), "the focus stays");

        front("Finder");
        place = show("before the click", OverlayPosition.middleMiddle);
        click(screenWidth / 2, place.y() + place.height() - 3);
        await("the click to reach TextEdit", () -> front().equals("TextEdit"));

        var menuBar = Integer.parseInt(textEdit("get size of menu bar 1").split(", ")[1]);
        place = show("below the menu bar", OverlayPosition.topLeft);
        assertEquals(0, place.x());
        assertEquals(menuBar, place.y(), 1, "the menu bar's height is the overlay's top");
        place = show("above the Dock", OverlayPosition.bottomMiddle);
        assertEquals(dockTop(), place.y() + place.height(), 8, "the Dock's top is the overlay's end; its list starts a few points above what it draws");

        textEdit("set value of attribute \"AXFullScreen\" of window 1 to true");
        await("full screen", () -> textEdit("get size of window 1").equals(screenWidth + ", " + screenHeight));
        await("the overlay to go away", () -> find("gone") == null);
        show("over a full-screen app", OverlayPosition.middleMiddle);
        assertEquals("true", textEdit("get value of attribute \"AXFullScreen\" of window 1"));
        assertEquals("TextEdit", front(), "the focus stays");
        await("the overlay to go away by itself", () -> find("gone again") == null);
    }

    private int dockTop() throws Exception {
        return Integer.parseInt(script("tell application \"System Events\" to tell process \"Dock\" to get position of list 1").split(", ")[1]);
    }

    /** Shows the overlay and tells where on the screen it is, in points. */
    private OverlayPlace.Rect show(String name, OverlayPosition position) throws Exception {
        var found = new AtomicReference<OverlayPlace.Rect>();
        await("the overlay " + name, () -> {
            app.getOutputStream().write((position + "\n").getBytes(StandardCharsets.UTF_8));
            app.getOutputStream().flush();
            Thread.sleep(300);
            found.set(find(name));
            return found.get() != null;
        });
        System.out.println(name + ": " + found.get());
        return found.get();
    }

    /** The overlay on a screenshot: its bottom rows are its color from side to side, and nothing else is as wide. */
    @Nullable
    private OverlayPlace.Rect find(String name) throws Exception {
        var file = shots.resolve(name + ".png");
        run("screencapture", "-x", file.toString());
        var screen = PngDecoder.decode(Files.readAllBytes(file));
        assertNotNull(screen, "a screenshot");
        var renderer = new OverlayRenderer();
        var height = renderer.setStyles(MacOverlayApp.look(OverlayPosition.middleMiddle));
        var pixels = screen.width() / screenWidth;
        for (var y = screen.height() - 1; y >= 0; y--) {
            var from = 0;
            for (var x = 0; x <= screen.width(); x++) {
                if (x == screen.width() || !isOverlay(screen.getRGB(x, y))) {
                    if (Math.abs(x - from - renderer.width() * pixels) <= pixels) {
                        return new OverlayPlace.Rect(from / pixels, (y + 1) / pixels - height, renderer.width(), height);
                    }
                    from = x + 1;
                }
            }
        }
        return null;
    }

    /** A screenshot has the screen's own colors, so nearly the one asked for. */
    private static boolean isOverlay(int color) {
        return near(color >> 16, MAGENTA >> 16) && near(color >> 8, MAGENTA >> 8) && near(color, MAGENTA);
    }

    private static boolean near(int channel, int wanted) {
        return Math.abs((channel & 0xFF) - (wanted & 0xFF)) < 80;
    }

    private static void click(int x, int y) throws InterruptedException {
        for (var type : new int[] { MOUSE_MOVED, MOUSE_DOWN, MOUSE_UP }) {
            var event = Function.getFunction("CoreGraphics", "CGEventCreateMouseEvent").invokePointer(new Object[] { null, type, (double) x, (double) y, 0 });
            Function.getFunction("CoreGraphics", "CGEventPost").invokeVoid(new Object[] { 0, event });
            Function.getFunction("CoreFoundation", "CFRelease").invokeVoid(new Object[] { event });
            Thread.sleep(80);
        }
    }

    private void front(String process) throws Exception {
        script("tell application \"System Events\" to set frontmost of process \"" + process + "\" to true");
        await(process + " in front", () -> front().equals(process));
    }

    private String front() throws Exception {
        return script("tell application \"System Events\" to get name of first process whose frontmost is true");
    }

    private String textEdit(String what) throws Exception {
        return script("tell application \"System Events\" to tell process \"TextEdit\" to " + what);
    }

    private String script(String script) throws Exception {
        return run("osascript", "-e", script);
    }

    private String run(String... command) throws IOException, InterruptedException {
        var result = processes.run(Duration.ofSeconds(20), command);
        if (result.exitCode() != 0) {
            System.out.println(String.join(" ", command) + " -> " + result);
        }
        return String.join("\n", result.stdout()).strip();
    }

    private interface Check {
        boolean isSo() throws Exception;
    }

    private static void await(String what, Check check) throws Exception {
        var deadline = System.nanoTime() + Duration.ofSeconds(60).toNanos();
        while (!check.isSo()) {
            assertTrue(System.nanoTime() < deadline, "waited in vain for " + what);
            Thread.sleep(200);
        }
    }
}
