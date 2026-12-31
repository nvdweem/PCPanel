package com.getpcpanel.integration.volume.overlay;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

import javax.annotation.Nullable;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.getpcpanel.device.provider.midi.template.MidiTemplate.ControlKind;
import com.getpcpanel.device.provider.midi.template.MidiTemplate.Rect;
import com.getpcpanel.device.provider.midi.template.MidiTemplate.TemplateControl;

/** What the mouse does as a hand, with the numbers of {@code virtual-pointer.spec.ts}. */
class VirtualDeviceHandTest {
    private static final TemplateControl FADER = control("fader", ControlKind.fader, 10, 100, null, false);
    private static final TemplateControl KNOB = control("knob", ControlKind.knob, 20, 20, null, true);
    private static final TemplateControl ENCODER = control("encoder", ControlKind.encoder, 20, 20, null, false);
    private static final TemplateControl BUTTON = control("button", ControlKind.button, 20, 10, null, false);

    private List<String> done;
    private int stands;
    private long now;
    private VirtualDeviceHand hand;

    @BeforeEach
    void setUp() {
        done = new ArrayList<>();
        stands = 100;
        now = 0;
        hand = new VirtualDeviceHand((control, gesture, value) -> done.add(control.id() + " " + gesture + (value == null ? "" : " " + value)), control -> stands, () -> now);
    }

    static TemplateControl control(String id, ControlKind kind, double w, double h, @Nullable Double rotation, boolean pressable) {
        return new TemplateControl(id, kind, null, null, List.of(), new Rect(0, 0, w, h, rotation), null, null, null, null, null, null, null, null, null, null, null,
                pressable ? true : null);
    }

    private void drag(TemplateControl control, int dx, int dy) {
        hand.take(control, 500, 500, 2.55, 1);
        hand.move(500 + dx, 500 + dy);
    }

    @Test
    void aFaderGoesAlongFromWhereItStandsOverItsOwnLength() {
        drag(FADER, 40, -50); // 255 pixels long
        hand.move(500, 100);
        hand.letGo();
        assertEquals(List.of("fader grab", "fader move 150", "fader move 255", "fader letGo"), done);
    }

    @Test
    void aFaderThatLiesDownGoesUpToTheRightAndATurnedOneTheWayItPoints() {
        drag(control("lying", ControlKind.fader, 100, 10, null, false), 20, 90);
        hand.letGo();
        drag(control("upside", ControlKind.fader, 10, 100, 180d, false), 0, 20);
        assertEquals(List.of("lying grab", "lying move 120", "lying letGo", "upside grab", "upside move 120"), done);
    }

    @Test
    void aKnobTurnsByMovingUpAndPressesWhenItIsClicked() {
        drag(KNOB, 0, -80);
        hand.letGo();
        assertEquals(List.of("knob grab", "knob move 228", "knob letGo"), done);
        done.clear();
        drag(KNOB, 2, -2); // a click with an unsteady hand
        hand.letGo();
        assertEquals(List.of("knob grab", "knob letGo", "knob press", "knob release"), done);
    }

    @Test
    void anEncoderTurnsByStepsToTheRightAndUp() {
        drag(ENCODER, 20, 0);
        hand.move(520, 480);
        hand.move(480, 500);
        hand.letGo();
        assertEquals(List.of("encoder grab", "encoder turn 2", "encoder turn 3", "encoder turn -7", "encoder letGo"), done);
    }

    @Test
    void aButtonIsDownForAsLongAsTheMouseIsWhereverItGoes() {
        drag(BUTTON, 300, 300);
        assertEquals(BUTTON, hand.held());
        hand.letGo();
        hand.letGo();
        assertEquals(List.of("button press", "button release"), done);
        assertNull(hand.held());
    }

    @Test
    void whatIsTakenAwayIsLetGoOfWithoutAClick() {
        hand.take(KNOB, 0, 0, 1, 1);
        hand.drop();
        hand.take(BUTTON, 0, 0, 1, 1);
        hand.drop();
        assertEquals(List.of("knob grab", "knob letGo", "button press", "button release"), done);
    }

    @Test
    void theWheelTurnsByTwoPercentOrAStep() {
        hand.scroll(FADER, 2);
        hand.scroll(FADER, -1); // goes on from where it was put, not from where the device still says it is
        hand.scroll(ENCODER, -3);
        hand.scroll(BUTTON, 1);
        assertEquals(List.of("fader move 110", "fader move 105", "encoder turn -3"), done);
    }

    @Test
    void aControlStaysWhereItWasPutUntilTheDeviceCaughtUp() {
        hand.scroll(FADER, 2);
        now = TimeUnit.MILLISECONDS.toNanos(499);
        assertEquals(110, hand.standsAt(FADER));
        stands = 80; // it follows a level now
        now = TimeUnit.MILLISECONDS.toNanos(500);
        assertEquals(80, hand.standsAt(FADER));
        assertFalse(hand.isSettling());
    }
}
