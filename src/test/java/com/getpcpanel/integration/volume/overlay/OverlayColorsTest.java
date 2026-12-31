package com.getpcpanel.integration.volume.overlay;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;

import com.getpcpanel.appwindow.UiTheme;
import com.getpcpanel.profile.Save;
import com.getpcpanel.util.image.PngEncoder;
import com.getpcpanel.util.image.Shades;
import com.getpcpanel.util.image.SystemCanvas;

class OverlayColorsTest {
    private static Save save(OverlayTheme theme, UiTheme window) {
        var save = new Save();
        save.setOverlayTheme(theme);
        save.setTheme(window);
        return save;
    }

    @Test
    void goesAlongWithTheWindowOrHasItsOwn() {
        assertTrue(OverlayColors.of(save(OverlayTheme.PCPANEL, UiTheme.LIGHT)).light());
        assertFalse(OverlayColors.of(save(OverlayTheme.PCPANEL, UiTheme.DARK)).light());
        assertTrue(OverlayColors.of(save(OverlayTheme.LIGHT, UiTheme.DARK)).light());
        assertFalse(OverlayColors.of(save(OverlayTheme.DARK, UiTheme.LIGHT)).light());
    }

    @Test
    void whatTheControlsDoHasAThemeOfItsOwn() {
        var save = save(OverlayTheme.DARK, UiTheme.DARK);
        assertFalse(OverlayColors.ofControls(save).light(), "as the window, unless chosen");
        save.setOverlayControlsTheme(OverlayTheme.LIGHT);
        assertTrue(OverlayColors.ofControls(save).light());
        assertFalse(OverlayColors.of(save).light());
        save.setOverlayTheme(OverlayTheme.LIGHT);
        save.setOverlayControlsTheme(OverlayTheme.PCPANEL);
        assertFalse(OverlayColors.ofControls(save).light());
    }

    @Test
    void eachThemeKeepsItsOwnColors() {
        var save = save(OverlayTheme.LIGHT, UiTheme.SYSTEM);
        save.setOverlayTextColor("#112233");
        save.setOverlayLightTextColor("#445566");
        assertEquals(0xFF445566, OverlayColors.of(save).text());
        save.setOverlayTheme(OverlayTheme.DARK);
        assertEquals(0xFF112233, OverlayColors.of(save).text());
    }

    /** With the bar as set and in the color of a white light; the pictures in target/overlay-theme are for looking at. */
    @Test
    void theBarIsReadableInBoth() throws IOException {
        var folder = Files.createDirectories(Path.of("target/overlay-theme"));
        for (var theme : new OverlayTheme[] { OverlayTheme.LIGHT, OverlayTheme.DARK }) {
            for (var light : new String[] { null, "#FFFFFF", "#FFEE00" }) {
                var renderer = new OverlayRenderer();
                var save = save(theme, UiTheme.SYSTEM);
                save.setSoftTakeoverKnobs(true);
                var height = renderer.setStyles(save);
                renderer.setName("Microsoft Edge");
                renderer.setValue(65);
                renderer.setMarker(85);
                renderer.setBarColorOverride(light);
                try (var canvas = SystemCanvas.create(renderer.width(), height, 1)) {
                    renderer.render(canvas);
                    var image = canvas.toImage();
                    Files.write(folder.resolve(theme + "-" + (light == null ? "own" : light.substring(1)) + ".png"), PngEncoder.encode(image));
                    assertEquals(theme == OverlayTheme.LIGHT, (image.getRGB(image.width() / 2, 6) & 0xFF) > 200);
                }
            }
        }
    }

    @Test
    void aLightColorIsDarkerInTheSameHue() {
        assertEquals(0xFF102030, Shades.noLighter(0xFF102030, 0.55), "dark enough already");
        var yellow = Shades.noLighter(0xFFFFEE00, 0.55);
        assertTrue((yellow >> 16 & 0xFF) < 160 && (yellow >> 16 & 0xFF) > (yellow & 0xFF), Integer.toHexString(yellow));
        var gray = Shades.noLighter(0xFFFFFFFF, 0.55);
        assertEquals(gray >> 16 & 0xFF, gray & 0xFF, 1);
    }
}
