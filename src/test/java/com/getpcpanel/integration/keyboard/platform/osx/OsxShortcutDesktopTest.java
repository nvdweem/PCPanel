package com.getpcpanel.integration.keyboard.platform.osx;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.getpcpanel.util.os.ProcessHelper;

/**
 * Presses keys on the Mac's desktop while Finder is in front, and looks whether the shortcuts of another program hear them. Needs a desktop
 * and the Accessibility permission for the terminal, so it only runs with {@code -Dpcpanel.shortcuttest=true}.
 */
@EnabledOnOs(OS.MAC)
@EnabledIfSystemProperty(named = "pcpanel.shortcuttest", matches = "true")
class OsxShortcutDesktopTest {
    private static final long TIMEOUT_NS = Duration.ofMinutes(1).toNanos();

    private final ProcessHelper processes = new ProcessHelper();
    private Path output;
    private Process app;

    @AfterEach
    void stop() {
        if (app != null) {
            ProcessHelper.stop(app);
        }
    }

    /** The JVM without {@code -XstartOnFirstThread} runs {@code main} on another thread, as a native image of Liberica NIK does. */
    @ParameterizedTest
    @ValueSource(booleans = { true, false })
    void hearsKeysWhileAnotherAppIsInFront(boolean mainOnFirstThread) throws Exception {
        output = Files.createTempFile("shortcuts", ".log");
        var classPath = System.getProperty("surefire.test.class.path", System.getProperty("java.class.path"));
        app = processes.startInteractive(Files.createTempFile("shortcuts", ".err").toFile(), Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "--enable-native-access=ALL-UNNAMED", mainOnFirstThread ? "-XstartOnFirstThread" : "-Xshare:auto", "-cp", classPath, OsxShortcutApp.class.getName());
        var reader = new Thread(() -> {
            try {
                Files.copy(app.getInputStream(), output, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            } catch (Exception e) {
                // the app ended
            }
        });
        reader.setDaemon(true);
        reader.start();

        await("ready ACTIVE ACTIVE");
        await("own K 40");
        assertEquals("German Z 16", lines().get(1));
        script("tell application \"Finder\" to activate");
        script("tell application \"System Events\" to key code 40 using {control down, option down}"); // K
        await("released a");
        script("tell application \"System Events\" to key code 44 using {command down, shift down}"); // /
        await("released b");
        assertEquals(List.of("pressed a", "released a", "pressed b", "released b"), lines().subList(3, 7));

        app.getOutputStream().write('\n');
        app.getOutputStream().flush();
        await("gone");
        script("tell application \"System Events\" to key code 40 using {control down, option down}");
        Thread.sleep(1_000);
        assertEquals("gone", lines().getLast());
    }

    private List<String> lines() throws Exception {
        return Files.readAllLines(output);
    }

    private void await(String line) throws Exception {
        var end = System.nanoTime() + TIMEOUT_NS;
        while (!lines().contains(line)) {
            assertTrue(System.nanoTime() < end && app.isAlive(), () -> "no '" + line + "' in " + read());
            Thread.sleep(100);
        }
    }

    private String read() {
        try {
            return lines().toString();
        } catch (Exception e) {
            return e.toString();
        }
    }

    private void script(String text) throws Exception {
        var result = processes.run(Duration.ofSeconds(20), "osascript", "-e", text);
        assertEquals(0, result.exitCode(), result::toString);
    }
}
