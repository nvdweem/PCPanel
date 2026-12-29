package com.getpcpanel.commands;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;

import java.nio.file.Path;
import java.util.Base64;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.getpcpanel.iconextract.IconServiceLinux;
import com.getpcpanel.integration.device.command.CommandBrightness;
import com.getpcpanel.integration.volume.platform.ISndCtrl;
import com.getpcpanel.util.image.ArgbImage;
import com.getpcpanel.util.image.PngEncoder;

/** The icons that come with PCPanel, or that the user chose, are the same on every system. */
class IconServiceBundledIconTest {
    private IconService icons;
    private Commands brightness;

    @BeforeEach
    void setUp() {
        icons = new IconService();
        icons.sndCtrl = ISndCtrl.noOp();
        icons.iconService = new IconServiceLinux(); // knows no app icons
        icons.iconHandlers = List.of();
        icons.init();
        brightness = new Commands(List.of(new CommandBrightness(null)), CommandsType.allAtOnce);
    }

    @Test
    void anActionHasItsBundledIcon() {
        assertNotNull(icons.BRIGHTNESS);
        assertSame(icons.BRIGHTNESS, icons.getImageFrom(brightness, null));
    }

    @Test
    void theChosenIconWins() {
        var chosen = "data:image/png;base64," + Base64.getEncoder().encodeToString(PngEncoder.encode(new ArgbImage(6, 4)));
        assertEquals(6, icons.getImageFrom(brightness, chosen).width());
        assertEquals(icons.OBS.width(), icons.getImageFrom(brightness, "/assets/obs.png").width());
    }

    @Test
    void aChosenIconThatCannotBeReadFallsBackToTheAction() {
        assertSame(icons.BRIGHTNESS, icons.getImageFrom(brightness, Path.of("missing.jpg").toAbsolutePath().toString()));
        assertSame(icons.BRIGHTNESS, icons.getImageFrom(brightness, "spotify"));
        assertSame(icons.BRIGHTNESS, icons.getImageFrom(brightness, "data:image/jpeg;base64,AAAA"));
    }
}
