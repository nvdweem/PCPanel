package com.getpcpanel.util.tray.mac;

import com.sun.jna.Platform;

/** Runs AppKit's event loop on the process's first thread, as the menu bar icon does in the app. */
public final class MacEventLoop {
    private MacEventLoop() {
    }

    public static void run() throws InterruptedException {
        MacMainThread.hold(() -> {
            runHere();
            return null;
        });
    }

    /** Waits until the loop runs: a window can't be shown before. At once on another system. */
    public static void await() throws InterruptedException {
        while (Platform.isMac() && !MacMainThread.isAvailable()) {
            Thread.sleep(20);
        }
    }

    private static void runHere() {
        MacAppKit.start(new MacAppKit.Handler() {
            @Override
            public void menuItemClicked(int tag) {
                // no menu
            }

            @Override
            public void reopen() {
                // nothing to open
            }

            @Override
            public void terminateRequested() {
                Runtime.getRuntime().halt(0);
            }
        });
        MacAppKit.runEventLoop();
    }
}
