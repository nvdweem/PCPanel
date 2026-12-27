package com.getpcpanel.platform.process;

import com.getpcpanel.util.os.ProcessHelper;

/**
 * PCPanel's side of the check of the GNOME Shell extension in a real session ({@code src/test/gnome/run.sh}): installs or
 * removes it, or prints the window in front twice a second.
 */
public final class GnomeFocusCheck {
    private GnomeFocusCheck() {
    }

    public static void main(String[] args) throws Exception {
        var extension = new GnomeExtension();
        extension.processes = new ProcessHelper();
        extension.focus = new GnomeFocus();
        extension.save = DesktopWindowsCheck.titles("titles".equals(args[0]));
        switch (args[0]) {
            case "install" -> extension.install();
            case "titles", "no-titles" -> extension.allowTitles();
            case "remove" -> extension.remove();
            case "watch" -> watch(extension, Integer.parseInt(args[1]));
            default -> {
                // the state alone
            }
        }
        if (!"watch".equals(args[0])) {
            print(extension.state());
        }
        System.exit(0);
    }

    private static void watch(GnomeExtension extension, int times) throws InterruptedException {
        var helper = new LinuxProcessHelper();
        helper.processHelper = extension.processes;
        helper.gnome = extension.focus;
        helper.gnomeExtension = extension;
        for (var i = 0; i < times; i++) {
            var window = helper.getActiveWindow();
            print(window.isPresent() ? window.get() : "none");
            Thread.sleep(500);
        }
    }

    private static void print(Object line) {
        System.out.println("> " + line); // NOSONAR - session.sh reads it
    }
}
