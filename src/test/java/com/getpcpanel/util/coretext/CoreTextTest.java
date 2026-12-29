package com.getpcpanel.util.coretext;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;

@EnabledOnOs(OS.MAC)
class CoreTextTest {
    @Test
    void drawsTheTextItMeasured() {
        try (var text = new CoreText()) {
            text.setFont("", true, 20);
            var line = text.draw("Spotify");
            assertTrue(text.ascent() > text.descent() && text.descent() > 0);
            assertTrue(line.width() >= text.width("Spotify"));
            assertTrue(IntStream.range(0, line.covered().length).anyMatch(i -> line.covered()[i] == (byte) 0xFF));
            assertTrue(text.width("Spotify and more") > text.width("Spotify"));
        }
    }

    @Test
    void lettersStandOnTheBaseline() {
        try (var text = new CoreText()) {
            text.setFont("Arial", false, 40);
            var line = text.draw("H");
            var lowest = IntStream.range(0, line.covered().length).filter(i -> (line.covered()[i] & 0xFF) > 128).max().orElseThrow() / line.width();
            assertEquals(line.baseline() - 1, lowest, 1);
        }
    }

    @Test
    void aFontThatIsNotInstalledIsTheSystemsOwn() {
        try (var text = new CoreText()) {
            text.setFont("", false, 20);
            var system = text.width("Microsoft Edge");
            text.setFont("No Such Font", false, 20);
            assertEquals(system, text.width("Microsoft Edge"));
            text.setFont("Courier New", false, 20);
            assertTrue(text.width("Microsoft Edge") > system);
        }
    }

    @Test
    void listsTheFontsByName() {
        var families = CoreText.fontFamilies();
        assertTrue(families.contains("Arial"));
        assertFalse(families.stream().anyMatch(name -> name.startsWith(".")));
    }
}
