package com.getpcpanel.device.provider.midi.template;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;

import com.getpcpanel.device.provider.midi.MidiTransport.MidiMessage;
import com.getpcpanel.device.provider.midi.template.MidiTemplate.ControlKind;
import com.getpcpanel.device.provider.midi.template.MidiTemplate.InputType;
import com.getpcpanel.device.provider.midi.template.MidiTemplate.RelativeEncoding;

class LearnedSourceTest {
    private static LearnedSource learn(int... statusData) {
        LearnedSource source = null;
        for (var i = 0; i < statusData.length; i += 3) {
            var message = new MidiMessage(statusData[i], statusData[i + 1], statusData[i + 2]);
            if (source == null) {
                source = LearnedSource.keyOf(message).map(LearnedSource::new).orElseThrow();
            }
            source.add(message);
        }
        return source;
    }

    private static LearnedSource learn(java.util.List<Integer> ccValues) {
        var source = new LearnedSource("cc:0:7");
        ccValues.forEach(v -> source.add(new MidiMessage(0xB0, 7, v)));
        return source;
    }

    @Test
    void pitchBendIsAFader() {
        var s = learn(0xE1, 0, 10, 0xE1, 0, 64, 0xE1, 0, 100);

        assertEquals(ControlKind.fader, s.kind());
        assertEquals(InputType.pitchBend, s.binding().type());
        assertEquals(1, s.binding().channel());
        assertEquals(100 << 7, s.lastValue());
    }

    @Test
    void aNoteIsAButton() {
        var s = learn(0x90, 94, 127, 0x90, 94, 0, 0x80, 94, 0);

        assertEquals(ControlKind.button, s.kind());
        assertEquals(InputType.note, s.binding().type());
        assertEquals(94, s.binding().number());
        assertEquals("note:0:94", s.key());
    }

    @Test
    void aControlChangeOfOnlyOnAndOffIsAButton() {
        var s = learn(0xB0, 20, 127, 0xB0, 20, 0, 0xB0, 20, 127);

        assertEquals(ControlKind.button, s.kind());
        assertEquals(InputType.ccButton, s.binding().type());
    }

    @Test
    void aControlChangeThatSweepsIsAKnob() {
        var s = learn(0xB0, 7, 10, 0xB0, 7, 11, 0xB0, 7, 12, 0xB0, 7, 40, 0xB0, 7, 90);

        assertEquals(ControlKind.knob, s.kind());
        assertEquals(InputType.cc, s.binding().type());
        assertNull(s.binding().encoding());
    }

    @Test
    void relativeEncodingsAreRecognized() {
        assertEquals(RelativeEncoding.signMagnitude, learn(0xB0, 16, 1, 0xB0, 16, 1, 0xB0, 16, 65, 0xB0, 16, 66).binding().encoding());
        assertEquals(RelativeEncoding.twosComplement, learn(0xB0, 16, 1, 0xB0, 16, 2, 0xB0, 16, 127, 0xB0, 16, 126).binding().encoding());
        assertEquals(RelativeEncoding.binaryOffset, learn(0xB0, 16, 65, 0xB0, 16, 66, 0xB0, 16, 63, 0xB0, 16, 62).binding().encoding());
        assertEquals(ControlKind.encoder, learn(0xB0, 16, 1, 0xB0, 16, 65).kind());
    }

    @Test
    void aFastTurnOfAnAcceleratingEncoderIsStillRelative() {
        var s = learn(0xB0, 16, 1, 0xB0, 16, 3, 0xB0, 16, 7, 0xB0, 16, 3, 0xB0, 16, 65, 0xB0, 16, 70, 0xB0, 16, 66);

        assertEquals(ControlKind.encoder, s.kind());
        assertEquals(RelativeEncoding.signMagnitude, s.binding().encoding());
    }

    @Test
    void anEncoderTurnedOneWayIsRecognized() {
        assertEquals(RelativeEncoding.twosComplement, learn(0xB0, 16, 127, 0xB0, 16, 127, 0xB0, 16, 126, 0xB0, 16, 127).binding().encoding());
        assertEquals(ControlKind.encoder, learn(0xB0, 16, 1, 0xB0, 16, 1, 0xB0, 16, 2, 0xB0, 16, 1).kind());
    }

    @Test
    void aKnobTurnedAroundTheMiddleIsAKnob() {
        assertNull(learn(0xB0, 7, 58, 0xB0, 7, 62, 0xB0, 7, 67, 0xB0, 7, 71).binding().encoding());
        assertNull(learn(0xB0, 7, 60, 0xB0, 7, 62, 0xB0, 7, 64, 0xB0, 7, 66).binding().encoding());
        assertEquals(ControlKind.knob, learn(0xB0, 7, 120, 0xB0, 7, 121, 0xB0, 7, 122, 0xB0, 7, 123).kind());
    }

    @Test
    void aKnobTurnedUpAndBackIsAKnob() {
        var top = new java.util.ArrayList<Integer>();
        for (var v = 112; v <= 127; v++) {
            top.add(v);
        }
        for (var v = 127; v >= 112; v--) {
            top.add(v);
        }
        assertEquals(ControlKind.knob, learn(top).kind());
        assertEquals(ControlKind.knob, learn(java.util.List.of(10, 11, 12, 13, 12, 11, 10, 11, 12)).kind());
    }

    @Test
    void aProgramChangeIsAButton() {
        var s = learn(0xC2, 5, 0);

        assertEquals(ControlKind.button, s.kind());
        assertEquals(InputType.programChange, s.binding().type());
        assertEquals("pc:2:5", s.key());
    }

    @Test
    void systemMessagesAreNotControls() {
        assertEquals(java.util.Optional.empty(), LearnedSource.keyOf(new MidiMessage(0xF8, 0, 0)));
    }
}
