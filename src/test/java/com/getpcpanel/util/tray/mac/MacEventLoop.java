package com.getpcpanel.util.tray.mac;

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
