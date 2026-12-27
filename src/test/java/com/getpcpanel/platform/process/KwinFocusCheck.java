package com.getpcpanel.platform.process;

import java.lang.reflect.Proxy;

import com.getpcpanel.util.os.ProcessHelper;

import jakarta.enterprise.event.Event;

/**
 * Prints the window in front for a number of seconds, as PCPanel's script in KWin reports it ({@code src/test/kde/run.sh}
 * runs it in Plasma sessions). Titles are left out on purpose: only their length shows.
 */
public final class KwinFocusCheck {
    private KwinFocusCheck() {
    }

    @SuppressWarnings("unchecked")
    public static void main(String[] args) throws Exception {
        var focus = new KwinFocus();
        focus.eventBus = (Event<Object>) Proxy.newProxyInstance(KwinFocusCheck.class.getClassLoader(), new Class<?>[] { Event.class }, (proxy, method, arguments) -> {
            print("pushed " + describe(focus.ask()));
            return null;
        });
        var start = System.nanoTime();
        print("first " + describe(focus.ask()) + " after " + (System.nanoTime() - start) / 1_000_000 + " ms");
        start = System.nanoTime();
        for (var i = 0; i < 1000; i++) {
            focus.ask();
        }
        print("script " + focus.feed.scriptName());
        print("1000 more took " + (System.nanoTime() - start) / 1_000_000 + " ms");
        for (var i = 0; i < Integer.parseInt(args[0]) * 2; i++) {
            Thread.sleep(500);
            print(describe(focus.ask()));
        }
        var helper = new LinuxProcessHelper();
        helper.processHelper = new ProcessHelper();
        helper.kwin = focus;
        print("resolved " + helper.getActiveWindow().map(LinuxProcessHelper.ActiveWindow::describe).orElse("none"));
        focus.stop(null);
        System.exit(0);
    }

    private static String describe(FocusAnswer answer) {
        var window = answer.window();
        return window == null ? "none (" + answer.detail() + ")"
                : window.windowClass() + ", title of " + (window.title() == null ? 0 : window.title().length());
    }

    private static void print(String line) {
        System.out.println("> " + line); // NOSONAR - the check reads it
    }
}
