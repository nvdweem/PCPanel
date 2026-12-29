package com.getpcpanel.integration.volume.overlay;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.getpcpanel.util.image.ArgbImage;
import com.getpcpanel.util.image.PngDecoder;
import com.getpcpanel.util.os.ProcessHelper;
import com.sun.jna.Function;

/**
 * Shows the real overlay on the Mac's desktop, over TextEdit, and looks at the screen: that it is there, over a full-screen
 * app too, that a click and the focus go to the app under it, and that it goes away. Needs a desktop and the Accessibility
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
        show("over a window");
        assertEquals("TextEdit", front(), "the focus stays");

        front("Finder");
        show("before the click");
        click(screenWidth / 2, overlay().y() + overlay().height() - 3);
        await("the click to reach TextEdit", () -> front().equals("TextEdit"));

        textEdit("set value of attribute \"AXFullScreen\" of window 1 to true");
        await("full screen", () -> textEdit("get size of window 1").equals(screenWidth + ", " + screenHeight));
        await("the overlay to go away", () -> !visible("gone"));
        show("over a full-screen app");
        assertEquals("true", textEdit("get value of attribute \"AXFullScreen\" of window 1"));
        assertEquals("TextEdit", front(), "the focus stays");
        await("the overlay to go away by itself", () -> !visible("gone again"));
    }

    /** Where the overlay belongs, in points. */
    private OverlayPlace.Rect overlay() {
        var look = MacOverlayApp.look();
        var renderer = new OverlayRenderer();
        var height = renderer.setStyles(look);
        return new OverlayPlace(look.getOverlayPosition(), look.getOverlayPadding()).on(new OverlayPlace.Rect(0, 0, screenWidth, screenHeight), renderer.width(), height);
    }

    private void show(String name) throws Exception {
        await("the overlay " + name, () -> {
            app.getOutputStream().write('\n');
            app.getOutputStream().flush();
            Thread.sleep(300);
            return visible(name);
        });
    }

    /** Whether the bottom corners of the overlay are where they belong; what is just outside them must not be the overlay. */
    private boolean visible(String name) throws Exception {
        var file = shots.resolve(name + ".png");
        run("screencapture", "-x", file.toString());
        var screen = PngDecoder.decode(Files.readAllBytes(file));
        assertNotNull(screen, "a screenshot");
        var at = overlay();
        var bottom = at.y() + at.height();
        var left = isOverlay(screen, at.x() + 2, bottom - 3);
        var right = isOverlay(screen, at.x() + at.width() - 3, bottom - 3);
        assertEquals(left, right, "both corners in " + file);
        assertTrue(!isOverlay(screen, at.x() - 3, bottom - 3) && !isOverlay(screen, at.x() + at.width() + 2, bottom - 3) && !isOverlay(screen, at.x() + 2, bottom + 2),
                "nothing of the overlay outside its place in " + file);
        return left;
    }

    /** A screenshot has the screen's own colors, so nearly the one asked for. */
    private boolean isOverlay(ArgbImage screen, int x, int y) {
        var pixels = screen.width() / screenWidth;
        var color = screen.getRGB(x * pixels, y * pixels);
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
