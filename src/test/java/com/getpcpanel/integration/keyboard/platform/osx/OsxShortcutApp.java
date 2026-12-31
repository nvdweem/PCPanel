package com.getpcpanel.integration.keyboard.platform.osx;

import java.time.Duration;
import java.util.List;

import com.getpcpanel.shortcuts.KeyCombo;
import com.getpcpanel.shortcuts.ShortcutKeys.Listener;
import com.getpcpanel.shortcuts.ShortcutKeys.Wanted;
import com.getpcpanel.util.tray.mac.MacEventLoop;
import com.getpcpanel.util.tray.mac.MacMainThread;
import com.sun.jna.Memory;

/** A program with only a shortcut, for {@link OsxShortcutDesktopTest}: it prints what it is told. */
final class OsxShortcutApp {
    private OsxShortcutApp() {
    }

    public static void main(String[] args) throws InterruptedException {
        var keys = new OsxShortcutKeys();
        var listener = new Listener() {
            @Override
            public void pressed(String id) {
                System.out.println("pressed " + id);
            }

            @Override
            public void released(String id) {
                System.out.println("released " + id);
            }
        };
        keys.apply(List.of(new Wanted("a", KeyCombo.parse("Ctrl+Alt+K").orElseThrow(), "test"), new Wanted("b", KeyCombo.parse("Win+Shift+/").orElseThrow(), "test")), listener);
        var states = new Thread(() -> {
            try {
                while (keys.registeredCount() < 2) {
                    Thread.sleep(100);
                }
                System.out.println("ready " + keys.state("a").status() + " " + keys.state("b").status());
                MacMainThread.run(OsxShortcutApp::printGermanZ, Duration.ofSeconds(20));
                System.in.read();
                keys.apply(List.of(), listener);
                while (keys.registeredCount() > 0) {
                    Thread.sleep(100);
                }
                System.out.println("gone");
                System.in.read();
            } catch (Exception e) {
                e.printStackTrace();
            }
            Runtime.getRuntime().halt(0);
        }, "shortcut test");
        states.setDaemon(true);
        states.start();
        MacEventLoop.run();
    }

    /** Z is where a US keyboard has Y (key code 16). */
    private static void printGermanZ() {
        var carbon = OsxKeyLayout.carbon();
        var sources = carbon.getFunction("TISCreateInputSourceList").invokePointer(new Object[] { null, 1 });
        var count = carbon.getFunction("CFArrayGetCount").invokeLong(new Object[] { sources });
        var id = new Memory(200);
        for (var i = 0L; i < count; i++) {
            var source = carbon.getFunction("CFArrayGetValueAtIndex").invokePointer(new Object[] { sources, i });
            var name = OsxKeyLayout.property(source, "kTISPropertyInputSourceID");
            carbon.getFunction("CFStringGetCString").invokeInt(new Object[] { name, id, id.size(), 0x08000100 }); // UTF-8
            if ("com.apple.keylayout.German".equals(id.getString(0))) {
                System.out.println("German Z " + OsxKeyLayout.keyCode('Z', source));
            }
        }
        System.out.println("own K " + OsxKeyLayout.keyCode("K"));
    }
}
