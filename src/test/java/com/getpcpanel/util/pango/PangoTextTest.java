package com.getpcpanel.util.pango;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.time.Duration;
import java.util.stream.IntStream;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;

@EnabledOnOs(OS.LINUX)
class PangoTextTest {
    @BeforeAll
    static void needsPango() {
        try {
            assumeTrue(!PangoText.fontFamilies().isEmpty(), "no fonts here");
        } catch (UnsatisfiedLinkError e) {
            assumeTrue(false, "no Pango here");
        }
    }

    @Test
    void drawsTheTextItMeasured() {
        try (var text = new PangoText()) {
            text.setFont("", true, 20);
            var line = text.draw("Spotify");
            assertTrue(text.ascent() > text.descent() && text.descent() > 0);
            assertTrue(line.width() >= text.width("Spotify"));
            assertTrue(IntStream.range(0, line.covered().length).anyMatch(i -> line.covered()[i] == (byte) 0xFF));
            assertTrue(text.width("Spotify and more") > text.width("Spotify"));
        }
    }

    /** GLib never forgets a type, so Pango, unloaded and loaded again, waits forever for one it registered before. */
    @Test
    void staysLoadedWhenNothingUsesIt() {
        assertTimeoutPreemptively(Duration.ofMinutes(1), () -> {
            for (var i = 0; i < 3; i++) {
                assertFalse(PangoText.fontFamilies().isEmpty());
                for (var j = 0; j < 5; j++) {
                    System.gc();
                    Thread.sleep(20); // JNA frees a library on a thread of its own
                }
            }
        });
    }
}
