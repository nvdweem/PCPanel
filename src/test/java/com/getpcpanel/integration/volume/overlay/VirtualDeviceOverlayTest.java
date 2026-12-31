package com.getpcpanel.integration.volume.overlay;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.getpcpanel.commands.PCPanelControlEvent;
import com.getpcpanel.device.DeviceHolder;
import com.getpcpanel.device.feedback.DeviceOnScreenEvent;
import com.getpcpanel.device.feedback.OutputLevelsChangedEvent;
import com.getpcpanel.device.provider.midi.MidiProvider;
import com.getpcpanel.device.provider.midi.template.MidiTemplate;
import com.getpcpanel.device.provider.midi.template.MidiTemplate.ControlKind;
import com.getpcpanel.device.provider.midi.template.MidiTemplate.TemplateControl;
import com.getpcpanel.device.provider.midi.virtual.VirtualFunctions;
import com.getpcpanel.device.provider.midi.virtual.VirtualInput;
import com.getpcpanel.device.provider.pcpanel.DeviceCommunicationHandler.ButtonPressEvent;
import com.getpcpanel.integration.device.command.CommandShowVirtualDevice.Place;
import com.getpcpanel.integration.volume.overlay.PointerWindow.Input;
import com.getpcpanel.integration.volume.overlay.PointerWindow.Kind;
import com.getpcpanel.profile.Save;
import com.getpcpanel.profile.SaveService;
import com.getpcpanel.rest.model.dto.VirtualInputDto;
import com.getpcpanel.shortcuts.ShortcutPressEvent;

import jakarta.enterprise.event.Event;

/** What a button shows and hides, and what the mouse does on it, with the real window's thread on no screen. */
class VirtualDeviceOverlayTest {
    private static final String DESK = "midi:virtual:desk";
    private static final String PANEL = "panel";
    private static final MidiTemplate TEMPLATE = new MidiTemplate(1, "t", "T", null, null, null,
            List.of(new TemplateControl("button", ControlKind.button, null, null, List.of(), new MidiTemplate.Rect(0, 0, 100, 50, null))), new MidiTemplate.Layout(100, 100, List.of()),
            null);

    @TempDir Path folder;
    private FakePointerWindow screen;
    private BlockingQueue<Object> events;
    private BlockingQueue<String> used;
    private VirtualDeviceOverlay sut;

    @SuppressWarnings("unchecked")
    @BeforeEach
    void setUp() {
        screen = new FakePointerWindow();
        events = new LinkedBlockingQueue<>();
        used = new LinkedBlockingQueue<>();
        var onScreen = screen;
        var controls = mock(MidiProvider.VirtualControls.class, i -> switch (i.getMethod().getName()) {
            case "template" -> TEMPLATE;
            case "controlAt" -> TEMPLATE.controls().getFirst();
            case "indexOf" -> 7;
            case "shown" -> new OutputLevelsChangedEvent(DESK, Map.of());
            default -> null;
        });
        sut = new VirtualDeviceOverlay();
        sut.root = folder.toString();
        sut.save = mock(SaveService.class, i -> i.getMethod().getReturnType() == Save.class ? new Save() : null);
        sut.devices = mock(DeviceHolder.class, i -> i.getMethod().getReturnType() == Optional.class ? Optional.empty() : null);
        sut.midi = mock(MidiProvider.class, i -> i.getMethod().getName().equals("virtualDevice") ? DESK.equals(i.getArgument(0)) ? Optional.of(controls) : Optional.empty() : null);
        sut.functions = mock(VirtualFunctions.class, i -> i.getMethod().getReturnType() == String.class ? "normal" : null);
        var hears = used;
        sut.input = mock(VirtualInput.class, i -> {
            if (i.getMethod().getName().equals("use")) {
                VirtualInputDto input = i.getArgument(1);
                hears.add(input.control() + " " + input.kind());
            }
            return null;
        });
        sut.events = mock(Event.class);
        var fired = events;
        doAnswer(i -> fired.add(i.getArgument(0))).when(sut.events).fire(any());
        sut.window = new VirtualDeviceWindow(() -> onScreen, new VirtualDevicePlace(folder));
    }

    @AfterEach
    void tearDown() {
        sut.window.close();
        sut.stop();
    }

    @Test
    void thePressThatOpenedItClosesItAndItOnlyShowsThingsMeanwhile() throws Exception {
        toggle(false, null);
        assertEquals(new DeviceOnScreenEvent(DESK), next(events));
        untilShown();
        toggle(false, null);
        assertEquals(new DeviceOnScreenEvent(null), next(events));
        untilHidden();
    }

    @Test
    void aHeldButtonShowsItUntilItComesUp() throws Exception {
        sut.onButton(new ButtonPressEvent(PANEL, 3, true));
        toggle(true, Duration.ofSeconds(10));
        assertEquals(new DeviceOnScreenEvent(DESK), next(events));
        untilShown();
        sut.onButton(new ButtonPressEvent(PANEL, 4, false)); // another one
        assertEquals(0, events.size());
        sut.onButton(new ButtonPressEvent(PANEL, 3, false));
        assertEquals(new DeviceOnScreenEvent(null), next(events));
        untilHidden();
    }

    @Test
    void theKeysOfAShortcutHoldItWithoutAnyDevice() throws Exception {
        sut.onShortcut(new ShortcutPressEvent("", true));
        sut.toggle(DESK, Place.middle, 0.5f, true, Duration.ofSeconds(10), "", PCPanelControlEvent.SHORTCUT);
        assertEquals(new DeviceOnScreenEvent(DESK), next(events));
        untilShown();
        sut.onShortcut(new ShortcutPressEvent("", false));
        assertEquals(new DeviceOnScreenEvent(null), next(events));
        untilHidden();
    }

    @Test
    void aShortPressOfAShortcutLeavesNothingBehind() {
        sut.onShortcut(new ShortcutPressEvent("", true));
        sut.onShortcut(new ShortcutPressEvent("", false));
        sut.toggle(DESK, Place.middle, 0.5f, true, Duration.ofSeconds(10), "", PCPanelControlEvent.SHORTCUT);
        assertEquals(0, events.size());
    }

    @Test
    void closingItWithAButtonOfItsOwnLetsGoOfThatOnce() throws Exception {
        toggle(false, null);
        untilShown();
        screen.does(new Input(Kind.down, screen.at.x() + screen.at.width() / 2, screen.at.y() + 60));
        assertEquals("7 press", next(used));
        toggle(false, null); // what that button does
        assertEquals("7 release", next(used));
        untilHidden();
        screen.does(new Input(Kind.up, 0, 0));
        toggle(false, null);
        untilShown();
        assertEquals(List.of(), List.copyOf(used), "let go of once");
    }

    private void toggle(boolean whileHeld, Duration visible) {
        sut.toggle(DESK, Place.middle, 0.5f, whileHeld, visible, PANEL, 3);
    }

    private void untilShown() throws InterruptedException {
        until("shown");
    }

    private void untilHidden() throws InterruptedException {
        until("hidden");
    }

    private void until(String what) throws InterruptedException {
        while (!what.equals(next(screen.told))) {
            // the pictures before it
        }
    }

    private static <T> T next(BlockingQueue<T> queue) throws InterruptedException {
        var next = queue.poll(30, TimeUnit.SECONDS);
        if (next == null) {
            throw new AssertionError("nothing happened");
        }
        return next;
    }
}
