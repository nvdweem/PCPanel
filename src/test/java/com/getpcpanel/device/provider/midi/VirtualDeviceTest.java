package com.getpcpanel.device.provider.midi;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.getpcpanel.device.VirtualDevices;
import com.getpcpanel.device.feedback.ControlPositionEvent;
import com.getpcpanel.device.feedback.FeedbackRefreshEvent;
import com.getpcpanel.device.feedback.DeviceOnScreenEvent;
import com.getpcpanel.device.feedback.ControlFace;
import com.getpcpanel.device.feedback.FeedbackOutputs;
import com.getpcpanel.device.feedback.OutputLevelsChangedEvent;
import com.getpcpanel.device.feedback.UiOpenEvent;
import com.getpcpanel.device.provider.midi.template.MidiTemplate;
import com.getpcpanel.device.provider.midi.template.MidiTemplateRegistry;
import com.getpcpanel.device.provider.pcpanel.DeviceCommunicationHandler.ButtonPressEvent;
import com.getpcpanel.device.provider.pcpanel.DeviceCommunicationHandler.KnobRotateEvent;
import com.getpcpanel.device.provider.pcpanel.DeviceScanner.DeviceConnectedEvent;
import com.getpcpanel.device.provider.pcpanel.DeviceScanner.DeviceDisconnectedEvent;
import com.getpcpanel.profile.Save;
import com.getpcpanel.profile.SaveService;

import jakarta.enterprise.event.Event;

/** Virtual devices on a PC where MIDI can't even be listed. */
class VirtualDeviceTest {
    private static final String TEMPLATE = """
            {"formatVersion": 1, "id": "desk", "name": "Desk", "layout": {"width": 100, "height": 100}, "controls": [
              {"id": "fader", "kind": "fader", "outputs": [], "rect": {"x": 0, "y": 0, "w": 5, "h": 50}},
              {"id": "knob", "kind": "knob", "pressable": true, "outputs": [], "rect": {"x": 10, "y": 0, "w": 10, "h": 10}},
              {"id": "jog", "kind": "wheel", "outputs": [], "rect": {"x": 30, "y": 0, "w": 10, "h": 10}},
              {"id": "mute", "kind": "button", "outputs": [], "rect": {"x": 50, "y": 0, "w": 10, "h": 10}}]}""";
    private static final int FADER = 0;
    private static final int KNOB = 1;
    private static final int JOG = 2;
    private static final int MUTE = 3;

    @TempDir Path userTemplates;
    private MidiProvider provider;
    private Save save;
    private List<Object> events;
    private AtomicInteger saves;
    private long now;

    @SuppressWarnings("unchecked")
    @BeforeEach
    void setUp() {
        save = new Save();
        events = new ArrayList<>();
        saves = new AtomicInteger();
        now = 1_000_000_000_000L;
        provider = new MidiProvider();
        provider.transport = mock(MidiTransport.class, i -> {
            throw new IllegalStateException("no MIDI on this PC");
        });
        provider.templates = new MidiTemplateRegistry("midi-templates-test", userTemplates);
        provider.templates.saveUser(MidiTemplate.read(TEMPLATE));
        var bus = (Event<Object>) mock(Event.class);
        doAnswer(i -> events.add(i.getArgument(0))).when(bus).fire(any());
        provider.eventBus = bus;
        provider.reconcileRunner = Runnable::run;
        provider.clock = () -> now;
        provider.saveService = new SaveService() {
            @Override
            public Save get() {
                return save;
            }

            @Override
            public void save() {
                saves.incrementAndGet();
            }
        };
    }

    private <T> List<T> all(Class<T> type) {
        return events.stream().filter(type::isInstance).map(type::cast).toList();
    }

    private MidiProvider.VirtualControls controls(String id) {
        return provider.virtualDevice(id).orElseThrow();
    }

    @Test
    void oneIsAddedAndOpensAgainAfterARestart() {
        var id = provider.addVirtual("My desk", "desk");

        assertTrue(VirtualDevices.isVirtual(id));
        assertEquals("My desk", save.getDeviceSave(id).getDisplayName());
        assertEquals("midi-template:desk", save.getDeviceSave(id).getDeviceKindId());
        assertEquals(1, all(DeviceConnectedEvent.class).size());

        provider.stop();
        events.clear();
        provider.start();
        assertEquals(id, all(DeviceConnectedEvent.class).getFirst().serialNum());
    }

    @Test
    void rescansAndSavesLeaveItOpen() {
        provider.addVirtual("My desk", "desk");
        events.clear();
        var before = saves.get();

        provider.rescan();
        provider.onSave(new SaveService.SaveEvent(save, false));

        assertEquals(List.of(), events);
        assertEquals(before, saves.get());
    }

    @Test
    void twoRunTheSameTemplateAndANewOneIsEmptyWithoutAPortName() {
        var first = provider.addVirtual(null, "desk");
        var second = provider.addVirtual(null, "desk");
        assertNotEquals(first, second);
        assertEquals("Desk 2", save.getDeviceSave(second).getDisplayName());

        var third = provider.addVirtual("Mixer", null);
        var template = provider.templates.find(provider.templateIdOf(third)).orElseThrow();
        assertEquals("Mixer", template.name());
        assertEquals(null, template.match());
        assertThrows(IllegalArgumentException.class, () -> provider.addVirtual("X", "missing"));
    }

    @Test
    void itGoesAndComesBackWithTheSave() {
        var id = provider.addVirtual("My desk", "desk");
        var ds = save.getDevices().remove(id); // undone
        provider.onSave(new SaveService.SaveEvent(save, false));
        assertFalse(provider.isOpen(id));
        assertEquals(1, all(DeviceDisconnectedEvent.class).size());

        save.getDevices().put(id, ds); // redone
        provider.onSave(new SaveService.SaveEvent(save, false));
        assertTrue(provider.isOpen(id));
    }

    @Test
    void anEditedTemplateIsRunAnew() {
        var id = provider.addVirtual("My desk", "desk");
        events.clear();
        provider.templates.saveUser(MidiTemplate.read(TEMPLATE.replace("\"id\": \"mute\", \"kind\": \"button\"", "\"id\": \"mute\", \"kind\": \"pad\"")));
        provider.templatesChanged();

        assertEquals(1, all(DeviceConnectedEvent.class).size());
        assertTrue(provider.isOpen(id));
    }

    @Test
    void itShowsThingsOnlyWhileTheUiIsOpen() {
        var id = provider.addVirtual("My desk", "desk");
        assertEquals(List.of(), provider.feedbackDevices());

        provider.onUiOpen(new UiOpenEvent(true));
        assertEquals(List.of(id), provider.feedbackDevices());
        assertEquals(List.of(new FeedbackRefreshEvent(id)), all(FeedbackRefreshEvent.class));

        provider.onUiOpen(new UiOpenEvent(false));
        assertEquals(List.of(), provider.feedbackDevices());
    }

    @Test
    void theOneOnTheScreenShowsThingsWithTheUiClosed() {
        var id = provider.addVirtual("My desk", "desk");
        provider.addVirtual("Another", "desk");

        provider.onDeviceOnScreen(new DeviceOnScreenEvent(id));
        assertEquals(List.of(id), provider.feedbackDevices());
        assertEquals(List.of(new FeedbackRefreshEvent(id)), all(FeedbackRefreshEvent.class));

        provider.onDeviceOnScreen(new DeviceOnScreenEvent(null));
        assertEquals(List.of(), provider.feedbackDevices());
    }

    @Test
    void theMouseGivesTheEventsAControllerGives() {
        var c = controls(provider.addVirtual("My desk", "desk"));
        c.move(FADER, 200);
        c.turn(JOG, 2);
        c.press(KNOB, true);
        c.press(MUTE, true);

        var turns = all(KnobRotateEvent.class);
        assertEquals(200, turns.getFirst().value());
        assertFalse(turns.getFirst().initial());
        assertEquals(2, turns.get(1).ticks());
        assertEquals(List.of(KNOB, MUTE), all(ButtonPressEvent.class).stream().map(ButtonPressEvent::button).toList());
        assertThrows(IllegalArgumentException.class, () -> c.move(MUTE, 1));
        assertThrows(IllegalArgumentException.class, () -> c.move(JOG, 1));
        assertThrows(IllegalArgumentException.class, () -> c.press(FADER, true));
        assertThrows(IllegalArgumentException.class, () -> c.press(99, true));
    }

    @Test
    void aControlFollowsItsLevelExceptInTheMousesHand() {
        var id = provider.addVirtual("My desk", "desk");
        provider.onUiOpen(new UiOpenEvent(true));
        var out = provider.feedbackOutputs(id).orElseThrow();
        out.writeLevel(FADER, 100);
        out.writeLevel(KNOB, 50);
        assertEquals(List.of(new ControlPositionEvent(id, FADER, 100), new ControlPositionEvent(id, KNOB, 50)), all(ControlPositionEvent.class));
        assertEquals(0, all(KnobRotateEvent.class).size(), "following a level runs no action");

        controls(id).grab(FADER, true);
        controls(id).move(FADER, 180);
        now += 10_000_000_000L; // held still for ten seconds
        out.writeLevel(FADER, 120); // the level it had a moment ago
        assertEquals(2, all(ControlPositionEvent.class).size());

        controls(id).grab(FADER, false);
        out.writeLevel(FADER, 180);
        assertEquals(2, all(ControlPositionEvent.class).size(), "it stands there already");
        out.writeLevel(FADER, 90);
        assertEquals(new ControlPositionEvent(id, FADER, 90), all(ControlPositionEvent.class).getLast());
    }

    @Test
    void aButtonShowsAnotherIconAndThenItsOwnAgain() {
        var id = provider.addVirtual("My desk", "desk");
        provider.onUiOpen(new UiOpenEvent(true));
        var out = provider.feedbackOutputs(id).orElseThrow();
        assertEquals(List.of(MUTE), out.outputs().stream().filter(o -> o.kind() == FeedbackOutputs.Kind.face).map(FeedbackOutputs.Output::index).toList());

        var muted = new ControlFace("volume-x", null);
        out.writeFace(MUTE, muted);
        out.writeFace(MUTE, muted);
        assertEquals(java.util.Map.of(MUTE, muted), all(OutputLevelsChangedEvent.class).getLast().faces());
        assertEquals(1, all(OutputLevelsChangedEvent.class).size());
        assertEquals(muted, out.shown(MUTE, FeedbackOutputs.Kind.face));

        out.writeFace(MUTE, null);
        assertEquals(java.util.Map.of(), all(OutputLevelsChangedEvent.class).getLast().faces());
    }

    @Test
    void anEncoderTurnsFromItsLevel() {
        var id = provider.addVirtual("My desk", "desk");
        provider.onUiOpen(new UiOpenEvent(true));
        provider.feedbackOutputs(id).orElseThrow().writeLevel(JOG, 100);
        controls(id).turn(JOG, 1);

        assertEquals(104, all(KnobRotateEvent.class).getFirst().value());
    }

    @Test
    void thereIsNothingToLearnTestOrDisconnect() {
        var id = provider.addVirtual("My desk", "desk");
        var fader = MidiTemplate.read(TEMPLATE).controls().getFirst();

        assertTrue(provider.learn(id, m -> {
        }).isEmpty());
        assertFalse(provider.testOutput(id, fader));
        assertThrows(IllegalArgumentException.class, () -> provider.setConnected(id, false));
    }
}
