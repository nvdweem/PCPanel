package com.getpcpanel.integration.keyboard.platform.osx;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.time.Duration;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.parallel.Isolated;

import com.getpcpanel.shortcuts.ModifierShortcutsDesktopCheck;
import com.getpcpanel.shortcuts.ModifierShortcutsDesktopCheck.Step;
import com.getpcpanel.util.os.ProcessHelper;

/** Presses real keys, so nobody should be typing meanwhile. */
@Isolated
@EnabledOnOs(OS.MAC)
@EnabledIfSystemProperty(named = "pcpanel.shortcuttest", matches = "true")
class OsxModifierKeysDesktopTest {
    @Test
    void seesWhatIsPressed() throws Exception {
        ModifierShortcutsDesktopCheck.check(new OsxModifierKeys(), OsxModifierKeysDesktopTest::press);
    }

    private static void press(List<Step> steps) throws IOException, InterruptedException {
        var script = new StringBuilder("tell application \"System Events\"\n");
        for (var step : steps) {
            var key = switch (step.key()) {
                case CTRL -> "control";
                case ALT, ALT_GR -> "option";
                case WIN -> "command";
                case K -> "\"k\"";
            };
            script.append(step.down() ? "key down " : "key up ").append(key).append("\ndelay ").append(step.millis() / 1000.0).append('\n');
        }
        var result = new ProcessHelper().run(Duration.ofSeconds(20), "osascript", "-e", script.append("end tell").toString());
        assertTrue(result.succeeded(), result.toString());
    }
}
