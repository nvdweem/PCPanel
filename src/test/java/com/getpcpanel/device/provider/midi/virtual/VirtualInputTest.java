package com.getpcpanel.device.provider.midi.virtual;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.getpcpanel.device.feedback.FeedbackRefreshEvent;
import com.getpcpanel.device.feedback.OutputLevelsChangedEvent;
import com.getpcpanel.device.provider.midi.MidiProvider;
import com.getpcpanel.device.provider.midi.template.MidiTemplate;
import com.getpcpanel.device.provider.midi.template.MidiTemplate.TemplateControl;
import com.getpcpanel.device.provider.pcpanel.DeviceScanner.DeviceDisconnectedEvent;
import com.getpcpanel.rest.model.dto.VirtualInputDto;
import com.getpcpanel.rest.model.dto.VirtualInputDto.Gesture;
import com.getpcpanel.util.concurrent.Debouncer;

import jakarta.enterprise.event.Event;

class VirtualInputTest {
    private static final String SERIAL = "midi:virtual:1";
    private VirtualInput input;
    private List<String> done;
    /** What runs once a held control has been silent for too long. */
    private Map<Object, Runnable> waiting;
    private Event<Object> events;

    @SuppressWarnings("unchecked")
    @BeforeEach
    void setUp() {
        done = new ArrayList<>();
        waiting = new HashMap<>();
        events = mock(Event.class);
        input = new VirtualInput();
        input.events = events;
        input.midi = new MidiProvider() {
            @Override
            public Optional<VirtualControls> virtualDevice(String deviceId) {
                return SERIAL.equals(deviceId) ? Optional.of(controls) : Optional.empty();
            }
        };
        input.functions = new VirtualFunctions();
        input.functions.midi = input.midi;
        input.functions.events = events;
        input.debouncer = new Debouncer() {
            @Override
            public void debounce(Object key, Runnable runnable, long delay, TimeUnit unit) {
                assertEquals(3_000, unit.toMillis(delay));
                waiting.put(key, runnable);
            }

            @Override
            public void cancel(Object key) {
                waiting.remove(key);
            }
        };
    }

    /** A button, one that switches to a second function, and a knob. */
    private final MidiTemplate template = new MidiTemplate(1, "t", "T", null, null, null, List.of(button("play", null), button("master", "master"), button("back", "normal")),
            new MidiTemplate.Layout(100, 100, List.of()), null);

    private static TemplateControl button(String id, String switchesTo) {
        return new TemplateControl(id, MidiTemplate.ControlKind.button, null, null, List.of(), new MidiTemplate.Rect(0, 0, 10, 10, null), null, null, null, null, null, null,
                null, null, switchesTo, null, null, null);
    }

    private final MidiProvider.VirtualControls controls = new MidiProvider.VirtualControls() {
        @Override
        public MidiTemplate template() {
            return template;
        }

        @Override
        public TemplateControl controlAt(int index) {
            return template.controls().get(index % 3);
        }

        @Override
        public Integer indexOf(String controlId) {
            return null;
        }

        @Override
        public OutputLevelsChangedEvent shown() {
            return new OutputLevelsChangedEvent(SERIAL, Map.of());
        }

        @Override
        public void press(int index, boolean pressed) {
            done.add((pressed ? "press " : "release ") + index);
        }

        @Override
        public void move(int index, int value) {
            done.add("move " + index + " " + value);
        }

        @Override
        public void turn(int index, int ticks) {
            done.add("turn " + index + " " + ticks);
        }

        @Override
        public void grab(int index, boolean on) {
            done.add((on ? "grab " : "let go ") + index);
        }
    };

    private void use(int control, Gesture kind, Integer value) {
        input.use(SERIAL, new VirtualInputDto(control, kind, value));
    }

    private void silence() {
        List.copyOf(waiting.values()).forEach(Runnable::run);
    }

    @Test
    void whatTheMouseDoesReachesTheControl() {
        use(1, Gesture.press, null);
        use(1, Gesture.release, null);
        use(2, Gesture.grab, null);
        use(2, Gesture.move, 128);
        use(2, Gesture.letGo, null);
        use(3, Gesture.turn, -2);

        assertEquals(List.of("press 1", "release 1", "grab 2", "move 2 128", "let go 2", "turn 3 -2"), done);
        assertEquals(0, waiting.size());
        verify(events).fire(any(FeedbackRefreshEvent.class));
    }

    @Test
    void aButtonHeldByAPageThatIsGoneIsReleasedOnce() {
        use(1, Gesture.press, null);
        use(1, Gesture.hold, null);
        silence();
        use(1, Gesture.release, null); // the page was only slow

        assertEquals(List.of("press 1", "release 1"), done);
    }

    @Test
    void holdingDoesNotPressAControlThatWasLetGo() {
        use(1, Gesture.press, null);
        silence();
        use(1, Gesture.hold, null);

        assertEquals(List.of("press 1", "release 1"), done);
        assertEquals(0, waiting.size());
    }

    @Test
    void aDeviceThatIsGoneHoldsNothing() {
        use(1, Gesture.press, null);
        input.onDisconnected(new DeviceDisconnectedEvent(SERIAL));

        assertEquals(0, waiting.size());
        use(1, Gesture.press, null); // pressed anew once it is back
        assertEquals(List.of("press 1", "press 1"), done);
    }

    @Test
    void onlyAVirtualDeviceIsUsed() {
        assertThrows(IllegalArgumentException.class, () -> input.use("midi:X-Touch One", new VirtualInputDto(1, Gesture.press, null)));
    }

    /** As the device would by itself, so every picture of it shows the same controls. */
    @Test
    void aButtonPutsTheDeviceInItsFunctionAndPressedAgainBackInNormal() {
        press(1);
        assertEquals("master", input.functions.of(SERIAL));
        verify(events).fire(new VirtualFunctionEvent(SERIAL, "master"));
        press(0);
        assertEquals("master", input.functions.of(SERIAL));
        press(1);
        assertEquals("normal", input.functions.of(SERIAL));
        press(1);
        press(2);
        assertEquals("normal", input.functions.of(SERIAL));
        assertThrows(IllegalArgumentException.class, () -> input.functions.show(SERIAL, "play"));
    }

    private void press(int index) {
        input.use(SERIAL, new VirtualInputDto(index, Gesture.press, null));
        input.use(SERIAL, new VirtualInputDto(index, Gesture.release, null));
    }
}
