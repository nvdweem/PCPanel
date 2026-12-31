package com.getpcpanel.integration.volume.overlay;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;
import java.util.function.ToIntFunction;

import javax.annotation.Nullable;

import com.getpcpanel.device.provider.midi.template.MidiTemplate.ControlKind;
import com.getpcpanel.device.provider.midi.template.MidiTemplate.TemplateControl;
import com.getpcpanel.rest.model.dto.VirtualInputDto.Gesture;

/**
 * Turns what the mouse does on a virtual device into what a hand does on a real one, with the same sums as Home
 * ({@code virtual-pointer.ts}, {@code template-device.component.ts}): a fader goes along from where it is taken, a knob
 * turns by moving up and down, an encoder or wheel by steps, a button is pressed for as long as the mouse is, and a knob
 * that can be pressed is when it is clicked without turning it.
 */
class VirtualDeviceHand {
    /** How far the mouse goes for a knob's whole range, in units of the screen. */
    static final int KNOB_TRAVEL = 160;
    /** How far it goes for one step of an encoder or wheel. */
    static final int STEP_TRAVEL = 8;
    /** One notch of the mouse wheel on a fader or knob: 2 % of 255. */
    static final int SCROLL_STEP = 5;
    /** Moving less than this is still a click. */
    static final int CLICK_SLOP = 4;
    /** How long a control stays drawn where the mouse put it, for the device's own position to catch up. */
    private static final long SETTLE_NANOS = TimeUnit.MILLISECONDS.toNanos(500);

    /** Where to the device hears what is done on it. */
    @FunctionalInterface
    interface Use {
        void use(TemplateControl control, Gesture gesture, @Nullable Integer value);
    }

    private record Held(TemplateControl control, int x, int y, int start, double travel, float scale) {
    }

    private record Put(int value, long at) {
    }

    private final Use use;
    /** Where a fader or knob stands by itself, 0–255. */
    private final ToIntFunction<TemplateControl> stands;
    private final LongSupplier clock;
    private final Map<String, Put> put = new HashMap<>();
    @Nullable private Held held;
    private boolean moved;
    private int steps;

    VirtualDeviceHand(Use use, ToIntFunction<TemplateControl> stands, LongSupplier clock) {
        this.use = use;
        this.stands = stands;
        this.clock = clock;
    }

    /** The control in the hand. */
    @Nullable
    TemplateControl held() {
        return held == null ? null : held.control;
    }

    /** Where a fader or knob stands: where the mouse put it, until its own position has caught up. */
    int standsAt(TemplateControl control) {
        var at = put.get(control.id());
        if (at == null) {
            return stands.applyAsInt(control);
        }
        if (control == held() || clock.getAsLong() - at.at < SETTLE_NANOS) {
            return at.value;
        }
        put.remove(control.id());
        return stands.applyAsInt(control);
    }

    /** Whether something is drawn where the mouse put it, so that it may have to be drawn elsewhere without anything happening. */
    boolean isSettling() {
        return !put.isEmpty();
    }

    /**
     * The mouse takes a control.
     *
     * @param unit  pixels to a unit of the device's layout
     * @param scale pixels to a unit of the screen
     */
    void take(TemplateControl control, int x, int y, double unit, float scale) {
        if (control.kind().outputOnly() || held != null) {
            return;
        }
        var length = Math.max(control.rect().w(), control.rect().h()) * unit;
        held = new Held(control, x, y, control.kind().digital() ? 0 : standsAt(control), control.kind() == ControlKind.fader ? length : KNOB_TRAVEL * scale, scale);
        moved = false;
        steps = 0;
        use.use(control, control.kind().digital() ? Gesture.press : Gesture.grab, null);
    }

    void move(int x, int y) {
        if (held == null || held.control.kind().digital()) {
            return;
        }
        var dx = x - held.x;
        var dy = y - held.y;
        if (!moved && Math.hypot(dx, dy) < CLICK_SLOP * held.scale) {
            return;
        }
        moved = true;
        if (held.control.kind().relative()) {
            var turned = (int) ((dx - dy) / (STEP_TRAVEL * held.scale));
            if (turned != steps) {
                use.use(held.control, Gesture.turn, turned - steps);
                steps = turned;
            }
            return;
        }
        put(held.control, (int) Math.round(held.start + along(held.control, dx, dy) / Math.max(held.travel, 1) * 255));
    }

    /** How far the mouse went in the direction in which the control goes up. */
    private static double along(TemplateControl control, int dx, int dy) {
        var rect = control.rect();
        if (control.kind() != ControlKind.fader) {
            return -dy;
        }
        // up for one that stands, to the right for one that lies down, and turned along with it
        var angle = Math.toRadians((rect.rotation() == null ? 0 : rect.rotation()) + (rect.w() > rect.h() ? 90 : 0));
        return dx * Math.sin(angle) - dy * Math.cos(angle);
    }

    /** The mouse button is up: a knob that was clicked rather than turned is pressed, when it can be. */
    void letGo() {
        var control = held();
        var clicked = !moved;
        drop();
        if (control != null && clicked && !control.kind().digital() && control.takesPress()) {
            use.use(control, Gesture.press, null);
            use.use(control, Gesture.release, null);
        }
    }

    /** Lets go of what is held without that being a click, as when the window closes. */
    void drop() {
        if (held == null) {
            return;
        }
        var control = held.control;
        held = null;
        put.computeIfPresent(control.id(), (id, at) -> new Put(at.value, clock.getAsLong()));
        use.use(control, control.kind().digital() ? Gesture.release : Gesture.letGo, null);
    }

    void scroll(TemplateControl control, int notches) {
        if (control.kind().outputOnly() || control.kind().digital()) {
            return;
        }
        if (control.kind().relative()) {
            use.use(control, Gesture.turn, notches);
        } else {
            put(control, standsAt(control) + notches * SCROLL_STEP);
        }
    }

    private void put(TemplateControl control, int to) {
        var value = Math.clamp(to, 0, 255);
        var changed = value != standsAt(control);
        put.put(control.id(), new Put(value, clock.getAsLong()));
        if (changed) {
            use.use(control, Gesture.move, value);
        }
    }
}
