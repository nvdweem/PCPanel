package com.getpcpanel.integration.keyboard.platform.linux;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.parallel.Isolated;

import com.getpcpanel.shortcuts.ModifierShortcutsDesktopCheck;
import com.getpcpanel.shortcuts.ModifierShortcutsDesktopCheck.Step;
import com.getpcpanel.util.os.ProcessHelper;

/** Presses keys in an X11 session through {@code xdotool}; {@code xvfb-run} gives one without a screen. */
@Isolated
@EnabledOnOs(OS.LINUX)
@EnabledIfSystemProperty(named = "pcpanel.shortcuttest", matches = "true")
class X11ModifierKeysDesktopTest {
    @Test
    void seesWhatIsPressed() throws Exception {
        ModifierShortcutsDesktopCheck.check(new X11ModifierKeys(), X11ModifierKeysDesktopTest::press);
    }

    private static void press(List<Step> steps) throws IOException, InterruptedException {
        var command = new ArrayList<>(List.of("xdotool"));
        for (var step : steps) {
            var key = switch (step.key()) {
                case CTRL -> "Control_L";
                case ALT -> "Alt_L";
                case ALT_GR -> "ISO_Level3_Shift";
                case WIN -> "Super_L";
                case K -> "k";
            };
            command.addAll(List.of(step.down() ? "keydown" : "keyup", key, "sleep", String.valueOf(step.millis() / 1000.0)));
        }
        var result = new ProcessHelper().run(Duration.ofSeconds(20), command.toArray(String[]::new));
        assertTrue(result.succeeded(), result.toString());
    }
}
