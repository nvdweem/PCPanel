package com.getpcpanel.shortcuts;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.getpcpanel.commands.Commands;
import com.getpcpanel.commands.CommandsType;
import com.getpcpanel.integration.device.command.CommandShowVirtualDevice;
import com.getpcpanel.integration.device.command.CommandShowVirtualDevice.Place;
import com.getpcpanel.integration.keyboard.command.CommandMedia;
import com.getpcpanel.integration.keyboard.command.CommandMedia.VolumeButton;
import com.getpcpanel.profile.Save;

class VirtualDeviceShortcutsTest {
    private static final String ONE = "midi:virtual:1";
    private static final String TWO = "midi:virtual:2";
    private Save save;

    @BeforeEach
    void setUp() {
        save = new Save();
    }

    @Test
    void isMadeChangedAndRemovedAmongTheOthers() {
        var other = new GlobalShortcut("other", "Ctrl+Alt+K", null, null, "");
        save.setShortcuts(List.of(other));
        assertNull(VirtualDeviceShortcuts.of(save, ONE).keys());

        VirtualDeviceShortcuts.set(save, ONE, "Ctrl+Alt+J", null);
        VirtualDeviceShortcuts.set(save, TWO, "Ctrl+Alt+L", null);
        var made = VirtualDeviceShortcuts.of(save, ONE);
        assertEquals("Ctrl+Alt+J", made.keys());
        assertEquals(ONE, save.getShortcuts().get(1).pressed().getCommand(CommandShowVirtualDevice.class).orElseThrow().getDevice());

        VirtualDeviceShortcuts.set(save, ONE, "Ctrl+Alt+H", null);
        assertEquals("Ctrl+Alt+H", VirtualDeviceShortcuts.of(save, ONE).keys());
        assertEquals(made.id(), VirtualDeviceShortcuts.of(save, ONE).id());
        assertEquals(3, save.getShortcuts().size());

        VirtualDeviceShortcuts.remove(save, ONE);
        assertNull(VirtualDeviceShortcuts.of(save, ONE).keys());
        assertEquals("Ctrl+Alt+L", VirtualDeviceShortcuts.of(save, TWO).keys());
        assertTrue(save.getShortcuts().contains(other));
    }

    @Test
    void oneThatDoesMoreKeepsTheRest() {
        var media = new CommandMedia(VolumeButton.playPause, List.of(), false);
        var show = new CommandShowVirtualDevice(ONE, null, null, false, null);
        save.setShortcuts(List.of(new GlobalShortcut("a", "Ctrl+Alt+K", new Commands(List.of(media, show), CommandsType.sequential), null, "")));
        VirtualDeviceShortcuts.set(save, ONE, "Ctrl+Alt+J", null);
        assertEquals(2, save.getShortcuts().getFirst().pressed().getCommands().size());
        VirtualDeviceShortcuts.remove(save, ONE);
        assertEquals(List.of(media), save.getShortcuts().getFirst().pressed().getCommands());
        assertEquals("Ctrl+Alt+J", save.getShortcuts().getFirst().keys());
    }

    @Test
    void offersKeysNoOtherShortcutHas() {
        var first = VirtualDeviceShortcuts.of(save, ONE).suggested();
        VirtualDeviceShortcuts.set(save, ONE, first, null);
        var second = VirtualDeviceShortcuts.of(save, TWO).suggested();
        assertTrue(KeyCombo.parse(first).isPresent());
        assertTrue(!first.equals(second), second);
    }

    @Test
    void showsTheDeviceAsChosenWhicheverDeviceIsNamed() {
        assertEquals(Place.mouse, VirtualDeviceShortcuts.of(save, ONE).show().getPlace());
        VirtualDeviceShortcuts.set(save, ONE, "Ctrl+Alt", new CommandShowVirtualDevice(TWO, Place.last, 80, true, 5));
        var show = VirtualDeviceShortcuts.of(save, ONE).show();
        assertEquals(ONE, show.getDevice());
        assertEquals(Place.last, show.getPlace());
        assertEquals(80, show.getSize());
        assertTrue(show.isWhileHeld());
        assertEquals(5, show.getSeconds());

        VirtualDeviceShortcuts.set(save, ONE, "Ctrl+Alt+Win", null);
        assertTrue(VirtualDeviceShortcuts.of(save, ONE).show().isWhileHeld(), "other keys leave the rest");
        VirtualDeviceShortcuts.set(save, ONE, "Ctrl+Alt+Win", new CommandShowVirtualDevice(ONE, null, null, false, null));
        assertTrue(!VirtualDeviceShortcuts.of(save, ONE).show().isWhileHeld());
        assertEquals(1, save.getShortcuts().size());
    }
}
