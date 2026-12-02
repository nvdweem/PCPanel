package com.getpcpanel.picker;

/** A platform's picker window, run by {@link PickerMain}. */
interface PickerBackend {
    /**
     * Shows the window and runs it on the calling thread until it closes. Returns the process exit status: 0 once the
     * window closed, {@link PickerMain#EXIT_UNAVAILABLE} when it could not be shown at all.
     */
    int run(PickerModel model, PickerListener listener);

    /** Moves the highlight to row {@code index}. Safe from any thread, also before the window shows. */
    void highlight(int index);

    /** Closes the window without a choice, which ends {@link #run}. Safe from any thread, also before it shows. */
    void close();
}
