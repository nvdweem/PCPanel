package com.getpcpanel.picker;

/** What happens in a picker window. A window reports {@link #chosen} or {@link #cancelled} once, and then closes. */
public interface PickerListener {
    /** The user moved the highlight in the window itself (arrow keys). */
    void highlighted(int index);

    /** The user chose a row: clicked it, or pressed Enter on it. */
    void chosen(int index);

    /** The window closed without a choice: Esc, Cancel, its close button, or {@code close} from the application. */
    void cancelled();

    /** The window could not be shown on this system at all. Only reported to the application. */
    default void unavailable() {
        cancelled();
    }
}
