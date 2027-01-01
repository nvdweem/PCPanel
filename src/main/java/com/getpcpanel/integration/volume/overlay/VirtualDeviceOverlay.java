package com.getpcpanel.integration.volume.overlay;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import javax.annotation.Nullable;

import org.apache.commons.lang3.StringUtils;

import com.getpcpanel.commands.PCPanelControlEvent;
import com.getpcpanel.device.DeviceHolder;
import com.getpcpanel.device.VirtualDevices;
import com.getpcpanel.device.feedback.ControlPositionEvent;
import com.getpcpanel.device.feedback.DeviceOnScreenEvent;
import com.getpcpanel.device.feedback.OutputLevelsChangedEvent;
import com.getpcpanel.device.feedback.ControlFace;
import com.getpcpanel.device.feedback.ShownText;
import com.getpcpanel.device.provider.midi.MidiProvider;
import com.getpcpanel.device.provider.midi.MidiProvider.VirtualControls;
import com.getpcpanel.device.provider.midi.template.MidiTemplate;
import com.getpcpanel.device.provider.midi.template.MidiTemplate.ControlKind;
import com.getpcpanel.device.provider.midi.template.MidiTemplate.TemplateControl;
import com.getpcpanel.device.provider.midi.template.TemplatePicture;
import com.getpcpanel.device.provider.midi.template.TemplatePicture.Look;
import com.getpcpanel.device.provider.midi.template.TemplatePicture.Shows;
import com.getpcpanel.device.provider.midi.virtual.VirtualFunctionEvent;
import com.getpcpanel.device.provider.midi.virtual.VirtualFunctions;
import com.getpcpanel.device.provider.midi.virtual.VirtualInput;
import com.getpcpanel.device.provider.pcpanel.DeviceCommunicationHandler.ButtonPressEvent;
import com.getpcpanel.device.provider.pcpanel.DeviceCommunicationHandler.KnobRotateEvent;
import com.getpcpanel.device.provider.pcpanel.DeviceScanner.DeviceDisconnectedEvent;
import com.getpcpanel.integration.device.command.CommandShowVirtualDevice.Place;
import com.getpcpanel.profile.SaveService;
import com.getpcpanel.rest.model.dto.VirtualInputDto;
import com.getpcpanel.shortcuts.ShortcutPressEvent;
import com.getpcpanel.rest.model.dto.VirtualInputDto.Gesture;
import com.getpcpanel.util.app.ShowMainEvent;

import org.eclipse.microprofile.config.inject.ConfigProperty;

import jakarta.annotation.PreDestroy;
import jakarta.annotation.Priority;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Event;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Inject;
import lombok.RequiredArgsConstructor;
import lombok.extern.log4j.Log4j2;

/** Shows a virtual device above the other windows, where the mouse uses it as a hand uses a real one. One at a time. */
@Log4j2
@ApplicationScoped
public class VirtualDeviceOverlay {
    /** After everything else that hears of a moved control, so that it is known where the control stands. */
    private static final int LAST = 3000;
    private static final long HOLD_NANOS = TimeUnit.SECONDS.toNanos(1);
    /** How many steps take a control without ends around once. */
    private static final int WHEEL_STEPS = 64;
    private static final int ENCODER_STEPS = 24;

    @Inject SaveService save;
    @Inject DeviceHolder devices;
    @Inject MidiProvider midi;
    @Inject VirtualInput input;
    @Inject VirtualFunctions functions;
    @Inject Event<Object> events;
    @ConfigProperty(name = "pcpanel.root") String root;

    private record Button(String serial, int index) {
    }

    private final Set<Button> down = new HashSet<>();
    @Nullable private Shown shown;
    @Nullable private Button shownWhile;
    @Nullable VirtualDeviceWindow window;
    /** What is done on the device, in order. An action may take its time, which the mouse must not notice. */
    private final ExecutorService worker = Executors.newSingleThreadExecutor(task -> {
        var thread = new Thread(task, "virtual-device-input");
        thread.setDaemon(true);
        return thread;
    });

    /**
     * Shows a virtual device, or hides it when it shows already.
     *
     * @param device    its serial; blank for the first one
     * @param size      of its usual size
     * @param whileHeld until the button comes up. A press that is only decided once the button is up (it has a hold or
     *                  double press action too) shows it for {@code visible} instead; keys that are up already show nothing
     * @param visible   how long it stays after it was last used; null for until it is closed
     * @param by        the device of the button that asks for it
     */
    public synchronized void toggle(String device, Place place, float size, boolean whileHeld, @Nullable Duration visible, String by, int button) {
        var pressed = new Button(by, button);
        if (whileHeld && button == PCPanelControlEvent.SHORTCUT && !down.contains(pressed)) {
            return; // a short press is told together with its release
        }
        var serial = StringUtils.isBlank(device) ? first() : device;
        if (!whileHeld && shown != null && shown.serial.equals(serial)) {
            close();
            return;
        }
        var controls = serial == null ? null : midi.virtualDevice(serial).orElse(null);
        if (controls == null) {
            log.info("The virtual device to show isn't there");
            return;
        }
        shownWhile = whileHeld && down.contains(pressed) ? pressed : null;
        shown = new Shown(serial, controls);
        events.fire(new DeviceOnScreenEvent(serial)); // it shows its state from now on, also while the UI is closed
        var settings = save.get();
        window().open(new VirtualDeviceWindow.Request(shown, place, size, shownWhile == null ? visible : null, OverlayColors.ofControls(settings),
                StringUtils.defaultIfBlank(settings.getOverlayFontFamily(), "Segoe UI")));
    }

    @Nullable
    private String first() {
        return save.get().getDevices().keySet().stream().filter(VirtualDevices::isVirtual).filter(serial -> midi.virtualDevice(serial).isPresent())
                   .min(Comparator.comparing(this::nameOf)).orElse(null);
    }

    private String nameOf(String serial) {
        return devices.getDevice(serial).map(device -> StringUtils.defaultString(device.getDisplayName())).orElse("");
    }

    private VirtualDeviceWindow window() {
        if (window == null) {
            window = new VirtualDeviceWindow(PointerWindow::ofThisSystem, new VirtualDevicePlace(Path.of(root)));
        }
        return window;
    }

    private synchronized void close() {
        if (shown != null) {
            shown = null;
            shownWhile = null;
            window().close();
            events.fire(new DeviceOnScreenEvent(null));
        }
    }

    private synchronized void closed(Shown what) {
        if (shown == what) {
            close();
        }
    }

    @Nullable
    private synchronized Shown shown(String serial) {
        return shown != null && shown.serial.equals(serial) ? shown : null;
    }

    /** Before {@code InputInterpreter} runs the press, which asks whether the button is down. */
    synchronized void onButton(@Observes @Priority(1) ButtonPressEvent event) {
        onPress(new Button(event.serialNum(), event.button()), event.pressed());
    }

    synchronized void onShortcut(@Observes ShortcutPressEvent event) {
        onPress(new Button(event.serial(), PCPanelControlEvent.SHORTCUT), event.pressed());
    }

    private void onPress(Button button, boolean pressed) {
        if (pressed) {
            down.add(button);
        } else if (down.remove(button) && button.equals(shownWhile)) {
            close();
        }
    }

    synchronized void onDisconnected(@Observes DeviceDisconnectedEvent event) {
        down.removeIf(button -> button.serial().equals(event.serialNum()));
        if (shown != null && (shown.serial.equals(event.serialNum()) || shownWhile != null && shownWhile.serial().equals(event.serialNum()))) {
            close();
        }
    }

    void onOutputs(@Observes OutputLevelsChangedEvent event) {
        var device = shown(event.serial());
        if (device != null) {
            device.outputs = event;
            device.changed = true;
        }
    }

    void onPosition(@Observes @Priority(LAST) ControlPositionEvent event) {
        changed(event.serial());
    }

    void onRotate(@Observes @Priority(LAST) KnobRotateEvent event) {
        changed(event.serialNum());
    }

    void onFunction(@Observes VirtualFunctionEvent event) {
        changed(event.serial());
    }

    private void changed(String serial) {
        var device = shown(serial);
        if (device != null) {
            device.changed = true;
        }
    }

    @PreDestroy
    void stop() {
        worker.shutdown();
    }

    /** The device on the screen: what the window asks of it, on the window's thread, unless said otherwise. */
    @RequiredArgsConstructor
    private final class Shown implements VirtualDeviceWindow.Device {
        private final String serial;
        private final VirtualControls controls;
        private final VirtualDeviceHand hand = new VirtualDeviceHand(this::use, this::stands, System::nanoTime);
        private final Deque<VirtualInputDto> waiting = new ArrayDeque<>();
        private final Map<String, Double> turns = new HashMap<>();
        /** Set from any thread. */
        @Nullable private volatile OutputLevelsChangedEvent outputs;
        private volatile boolean changed = true;
        @Nullable private Look look;
        private boolean lookedInBlink;
        private long heldAt;

        @Override
        public String serial() {
            return serial;
        }

        @Override
        public String name() {
            return nameOf(serial);
        }

        @Override
        public MidiTemplate template() {
            return controls.template();
        }

        @Override
        public String function() {
            return functions.of(serial);
        }

        @Override
        public VirtualDeviceHand hand() {
            return hand;
        }

        private int stands(TemplateControl control) {
            var index = controls.indexOf(control.id());
            return index == null ? 0 : devices.getDevice(serial).filter(device -> device.hasKnobRotation(index)).map(device -> device.getKnobRotation(index)).orElse(0);
        }

        @Override
        public Look look(OverlayColors colors, VirtualDeviceHand hand) {
            keepHold();
            var inBlink = System.currentTimeMillis() % 1000 < 500;
            if (look != null && !changed && hand.held() == null && !hand.isSettling() && inBlink == lookedInBlink) {
                return look;
            }
            changed = false; // before reading, so that what changes meanwhile is read next time
            lookedInBlink = inBlink;
            var now = outputs == null ? controls.shown() : outputs;
            var lit = new HashSet<String>();
            var levels = new HashMap<String, Double>();
            var rings = new HashMap<String, Integer>();
            var texts = new HashMap<String, ShownText>();
            var faces = new HashMap<String, ControlFace>();
            for (var control : TemplatePicture.shown(controls.template(), function())) {
                var id = control.id();
                var index = controls.indexOf(id);
                if (index == null) {
                    continue;
                }
                var light = now.lights().get(index);
                if (light != null && (inBlink || !"blink".equals(light))) {
                    lit.add(id);
                }
                if (now.levels().containsKey(index)) {
                    rings.put(id, now.levels().get(index));
                }
                if (now.faces().containsKey(index)) {
                    faces.put(id, now.faces().get(index));
                }
                if (now.texts().containsKey(index)) {
                    texts.put(id, now.texts().get(index));
                }
                if (control.kind() == ControlKind.fader || control.kind() == ControlKind.knob) {
                    levels.put(id, hand.standsAt(control) / 255d);
                }
            }
            var held = hand.held() == null ? Set.<String>of() : Set.of(hand.held().id());
            look = new Look(Set.of(), lit, levels, colors.bar() | 0xFF000000, colors.light(), new Shows(rings, texts, Map.copyOf(turns), held, faces));
            return look;
        }

        /** Says that what is held still is, or it would be let go of. */
        private void keepHold() {
            var now = System.nanoTime();
            if (hand.held() != null && now - heldAt > HOLD_NANOS) {
                use(hand.held(), Gesture.hold, null);
            }
        }

        private void use(TemplateControl control, Gesture gesture, @Nullable Integer value) {
            var index = controls.indexOf(control.id());
            if (index == null) {
                return;
            }
            heldAt = System.nanoTime();
            changed = true;
            if (gesture == Gesture.turn && value != null) {
                turns.merge(control.id(), value * 360d / (control.kind() == ControlKind.wheel ? WHEEL_STEPS : ENCODER_STEPS), Double::sum);
            }
            var next = new VirtualInputDto(index, gesture, value);
            synchronized (waiting) {
                var last = waiting.peekLast();
                if (gesture == Gesture.move && last != null && last.kind() == Gesture.move && last.control() == index) {
                    waiting.removeLast(); // of a drag only where it is now matters
                    waiting.add(next);
                    return;
                }
                waiting.add(next);
            }
            worker.execute(this::useNext);
        }

        /** On the worker. */
        private void useNext() {
            VirtualInputDto next;
            synchronized (waiting) {
                next = waiting.poll();
            }
            try {
                input.use(serial, next);
            } catch (RuntimeException e) { // the device went away meanwhile, or an action failed
                log.debug("Control {} of the virtual device could not be used", next.control(), e);
            }
        }

        @Override
        public void open(TemplateControl control) {
            var index = controls.indexOf(control.id());
            if (index != null) {
                var kind = control.kind().outputOnly() ? "o" : control.kind().digital() ? "b" : "";
                var path = "/control/" + URLEncoder.encode(serial, StandardCharsets.UTF_8) + "/" + kind + index;
                worker.execute(() -> events.fire(new ShowMainEvent(path)));
            }
        }

        @Override
        public void closed() {
            VirtualDeviceOverlay.this.closed(this);
        }
    }
}
