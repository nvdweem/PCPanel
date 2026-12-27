package com.getpcpanel.platform.process;

import javax.annotation.Nullable;

/**
 * What the desktop itself said about the window in front: {@code window} is null while none is, {@code answered} is false
 * when it gave no answer, for {@code detail}.
 */
record FocusAnswer(boolean answered, @Nullable Window window, String detail) {
    record Window(int pid, @Nullable String windowClass, @Nullable String title) {
    }

    static FocusAnswer none(String detail) {
        return new FocusAnswer(false, null, detail);
    }

    static FocusAnswer of(int pid, @Nullable String windowClass, @Nullable String title) {
        return pid <= 0 ? new FocusAnswer(true, null, "no window is focused")
                : new FocusAnswer(true, new Window(pid, windowClass, title), "resolved the focused window (pid " + pid + ")");
    }
}
