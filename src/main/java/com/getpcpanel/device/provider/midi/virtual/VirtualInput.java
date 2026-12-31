package com.getpcpanel.device.provider.midi.virtual;

import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

import com.getpcpanel.device.feedback.FeedbackRefreshEvent;
import com.getpcpanel.device.provider.midi.MidiProvider;
import com.getpcpanel.device.provider.pcpanel.DeviceScanner.DeviceDisconnectedEvent;
import com.getpcpanel.rest.model.dto.VirtualInputDto;
import com.getpcpanel.util.concurrent.Debouncer;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Event;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Inject;
import lombok.extern.log4j.Log4j2;

/**
 * The one way in for what the mouse does on a virtual device. A control that is held is let go of by itself when the page
 * that holds it is gone, so a push-to-talk never sticks: whoever holds one says so every second ({@code hold}).
 */
@Log4j2
@ApplicationScoped
public class VirtualInput {
    /** How long a held control stays held without a word. */
    static final long HOLD_MS = 3_000;

    @Inject MidiProvider midi;
    @Inject Debouncer debouncer;
    @Inject VirtualFunctions functions;
    @Inject Event<Object> events;

    private final Set<Held> held = ConcurrentHashMap.newKeySet();

    /** Does {@code input} on device {@code serial}; refuses what isn't a virtual device or a control used that way. */
    public void use(String serial, VirtualInputDto input) {
        var device = midi.virtualDevice(serial).orElseThrow(() -> new IllegalArgumentException("No virtual device " + serial));
        var index = input.control();
        var press = new Held(serial, index, true);
        var grab = new Held(serial, index, false);
        switch (input.kind()) {
            case press -> {
                if (!held.contains(press)) {
                    device.press(index, true);
                    functions.pressed(serial, device.controlAt(index));
                }
                keep(press);
            }
            case release -> letGo(press);
            case grab -> {
                device.grab(index, true);
                keep(grab);
            }
            case letGo -> letGo(grab);
            case move -> device.move(index, Objects.requireNonNullElse(input.value(), 0));
            case turn -> device.turn(index, Objects.requireNonNullElse(input.value(), 0));
            case hold -> {
                if (held.contains(press)) {
                    keep(press);
                }
                if (held.contains(grab)) {
                    keep(grab);
                }
            }
        }
    }

    private void keep(Held what) {
        held.add(what);
        debouncer.debounce(what, () -> letGo(what), HOLD_MS, TimeUnit.MILLISECONDS);
    }

    private void letGo(Held what) {
        if (!held.remove(what)) { // let go of already
            return;
        }
        debouncer.cancel(what);
        midi.virtualDevice(what.serial()).ifPresent(device -> {
            try {
                if (what.press()) {
                    device.press(what.index(), false);
                } else {
                    device.grab(what.index(), false);
                    events.fire(new FeedbackRefreshEvent(what.serial())); // it follows its level again
                }
            } catch (IllegalArgumentException e) {
                log.debug("Control {} of {} is gone", what.index(), what.serial());
            }
        });
    }

    /** The device is gone, and with it what was held: its buttons are released by the disconnect itself. */
    void onDisconnected(@Observes DeviceDisconnectedEvent event) {
        for (var what : held) {
            if (what.serial().equals(event.serialNum()) && held.remove(what)) {
                debouncer.cancel(what);
            }
        }
    }

    /** A button held down, or else a turning control in the mouse's hand. */
    record Held(String serial, int index, boolean press) {
    }
}
