package com.getpcpanel.integration.keyboard.platform.linux;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

import java.util.List;
import java.util.Map;
import java.util.Set;

import org.freedesktop.dbus.types.Variant;
import org.junit.jupiter.api.Test;

import com.getpcpanel.shortcuts.KeyCombo;
import com.getpcpanel.shortcuts.ShortcutKeys.Wanted;
import com.getpcpanel.util.dbus.PortalGlobalShortcuts.Shortcut;

class PortalShortcutKeysTest {
    private static KeyCombo combo(String keys) {
        return KeyCombo.parse(keys).orElseThrow();
    }

    @Test
    void writesKeysAsThePortalReadsThem() {
        assertEquals("CTRL+ALT+k", PortalShortcutKeys.trigger(combo("Ctrl+Alt+K")));
        assertEquals("LOGO+Page_Up", PortalShortcutKeys.trigger(combo("Win+PageUp")));
        assertEquals("F13", PortalShortcutKeys.trigger(combo("F13")));
        assertEquals("CTRL+SHIFT+slash", PortalShortcutKeys.trigger(combo("Ctrl+Shift+/")));
    }

    @Test
    void otherKeysMakeAnotherShortcutForTheDesktop() {
        var before = PortalShortcutKeys.name(new Wanted("a", combo("Ctrl+Alt+K"), "Mute"));
        assertEquals("a-ctrl-alt-k", before);
        assertEquals(before, PortalShortcutKeys.name(new Wanted("a", combo("Ctrl+Alt+K"), "Play")));
        assertNotEquals(before, PortalShortcutKeys.name(new Wanted("a", combo("Ctrl+Alt+L"), "Mute")));
    }

    @Test
    void findsTheNewNamesAmongTheAllowedOnes() {
        assertEquals(Map.of("a-ctrl-alt-k", "a-ctrl-alt-k_again_x1"), PortalShortcutKeys.renamed(Set.of("a-ctrl-alt-k_again_x1", "b-ctrl-alt-j")));
    }

    @Test
    void readsTheKeysTheDesktopGave() {
        var gnome = Map.<String, Variant<?>>of("trigger_description", new Variant<>("Press <Control><Alt>k"));
        var kde = Map.<String, Variant<?>>of("trigger_description", new Variant<>("Ctrl+Alt+K"));
        var none = Map.<String, Variant<?>>of("description", new Variant<>("Mute"));
        assertEquals(Map.of("a", "Ctrl+Alt+K", "b", "Ctrl+Alt+K", "c", ""),
                PortalShortcutKeys.keys(List.of(new Shortcut("a", gnome), new Object[] { "b", kde }, List.of("c", none))));
        assertEquals(Map.of(), PortalShortcutKeys.keys(null));
    }
}
