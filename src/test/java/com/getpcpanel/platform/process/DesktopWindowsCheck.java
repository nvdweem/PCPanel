package com.getpcpanel.platform.process;

import java.util.stream.Collectors;

import com.getpcpanel.profile.Save;
import com.getpcpanel.profile.SaveService;

/** Prints the windows the desktop lists once a second ({@code src/test/kde} and {@code src/test/gnome}): {@code titles|no-titles|switch <seconds>},
 * where {@code switch} allows titles every other second. */
public final class DesktopWindowsCheck {
    private DesktopWindowsCheck() {
    }

    public static void main(String[] args) throws Exception {
        var windows = new DesktopWindows();
        windows.gnome = new GnomeFocus();
        windows.save = titles("titles".equals(args[0]));
        if ("switch".equals(args[0])) {
            windows.save = titles(true);
            windows.list();
        }
        var focus = KwinFocus.isSession() ? new KwinFocus().ask() : windows.gnome.ask(); // the scripts in KWin work next to each other
        System.out.println("> focus " + focus.answered()); // NOSONAR
        for (var i = 0; i < Integer.parseInt(args[1]); i++) {
            System.out.println("> " + windows.list().map(list -> list.stream() // NOSONAR - session.sh reads it
                                             .map(w -> w.windowClass() + "=" + w.title() + (w.attention() ? "!" : "")).sorted().collect(Collectors.joining(", ", "[", "]")))
                                             .orElse("no answer"));
            Thread.sleep(1000);
            if ("switch".equals(args[0])) {
                windows.save = titles(i % 2 == 1);
            }
        }
        windows.stop(null);
        System.exit(0);
    }

    /** Settings that allow the titles of all windows, or don't. */
    static SaveService titles(boolean allowed) {
        var save = new Save();
        save.setWindowTitles(allowed);
        return new SaveService() {
            @Override
            public Save get() {
                return save;
            }
        };
    }
}
