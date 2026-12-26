package com.getpcpanel.integration.volume.choose;

/**
 * Which row of the app picker a knob points at. Where the highlight starts depends on where the knob stands when the
 * picker opens: in the bottom 10 % of its range on the first row, in the top 10 % on the last, anywhere else on the
 * app the dial already controls. From there every {@code step} of a turn moves one row (turning up moves down the
 * list), and each knob position stays tied to its row, so turning back returns to where the highlight was. When the rows
 * on one side do not fit in the knob's remaining travel at that step, that side's step shrinks so the last row is still
 * reachable.
 *
 * <p>Once the highlight reaches the first or last row, that row is tied to the knob where it got there, and to every
 * position further past it the knob reaches. All other rows then lie on one side, so from then on they are spaced
 * evenly, whichever way the knob turns.
 *
 * <p>A control that sends steps (a jog wheel) has no position to go by: it starts on the app it already controls and
 * every so many steps it turns move one row ({@link #step}), stopping at the first and last.
 */
final class ChooseAppScroll {
    static final float EDGE = 0.10f;
    /** The smallest step, in parts of the knob's range: a few readings, so a jittery knob does not flicker. */
    static final float MIN_STEP = 3f / 255;
    private static final float EPSILON = 1e-4f;

    private final int count;
    private final float step;
    private int anchorIndex;
    private float anchorPosition;
    private float forwardStep;
    private float backStep;
    private int index;
    /** For a control that sends steps: how many move one row, and those turned since the last row. */
    private int stepsPerRow = 1;
    private int turned;

    /**
     * @param count    the number of rows
     * @param current  the row of the app the dial controls now, -1 for none
     * @param raw      where the knob stands, 0..255
     * @param step     how far (0..1 of the knob's range) one row is
     */
    ChooseAppScroll(int count, int current, int raw, float step) {
        this.count = count;
        this.step = Math.max(MIN_STEP, step);
        var position = position(raw);
        int start;
        if (position < EDGE) {
            start = 0;
        } else if (position > 1 - EDGE) {
            start = count - 1;
        } else {
            start = current >= 0 && current < count ? current : 0;
        }
        rebase(start, raw);
    }

    private ChooseAppScroll(int count, int current, int stepsPerRow) {
        this.count = count;
        this.stepsPerRow = Math.max(1, stepsPerRow);
        step = MIN_STEP;
        rebase(Math.max(0, current), 0);
    }

    /** For a control that sends steps. */
    static ChooseAppScroll stepping(int count, int current, int stepsPerRow) {
        return new ChooseAppScroll(count, current, stepsPerRow);
    }

    /** Follows {@code steps} turned, down the list for steps up; returns whether the highlighted row changed. */
    boolean step(int steps) {
        turned += steps;
        var rows = turned / stepsPerRow;
        turned -= rows * stepsPerRow;
        var wanted = (long) index + rows;
        var next = (int) Math.clamp(wanted, 0, Math.max(0, count - 1));
        if (next != wanted) {
            turned = 0; // past the end: turning back counts from there
        }
        var changed = next != index;
        index = next;
        return changed;
    }

    /** The highlighted row. */
    int index() {
        return index;
    }

    /** Ties row {@code row} to knob position {@code raw}: the highlight moved some other way (the arrow keys). */
    void rebase(int row, int raw) {
        anchorIndex = Math.clamp(row, 0, Math.max(0, count - 1));
        anchorPosition = position(raw);
        turned = 0;
        index = anchorIndex;
        var after = count - 1 - anchorIndex;
        forwardStep = after > 0 ? Math.max(MIN_STEP, Math.min(step, (1 - anchorPosition) / after)) : step;
        backStep = anchorIndex > 0 ? Math.max(MIN_STEP, Math.min(step, anchorPosition / anchorIndex)) : step;
    }

    /** Follows the knob to {@code raw}; returns whether the highlighted row changed. */
    boolean move(int raw) {
        var delta = position(raw) - anchorPosition;
        var rows = delta >= 0 ? (int) (delta / forwardStep + EPSILON) : -(int) (-delta / backStep + EPSILON);
        var last = Math.max(0, count - 1);
        var next = Math.clamp(anchorIndex + rows, 0, last);
        var changed = next != index;
        var position = position(raw);
        if (next == last && (anchorIndex != last || position > anchorPosition)
                || next == 0 && (anchorIndex != 0 || position < anchorPosition)) {
            rebase(next, raw);
        }
        index = next;
        return changed;
    }

    private static float position(int raw) {
        return Math.clamp(raw, 0, 255) / 255f;
    }
}
