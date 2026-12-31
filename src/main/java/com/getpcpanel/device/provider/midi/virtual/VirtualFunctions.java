package com.getpcpanel.device.provider.midi.virtual;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import com.getpcpanel.device.provider.midi.MidiProvider;
import com.getpcpanel.device.provider.midi.template.MidiTemplate;
import com.getpcpanel.device.provider.midi.template.MidiTemplate.TemplateControl;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Event;
import jakarta.inject.Inject;

/**
 * The function each virtual device is in: a button such as Master gives some of its controls a second function, which a
 * real device does by itself. Kept until PCPanel closes, and the same wherever the device shows.
 */
@ApplicationScoped
public class VirtualFunctions {
    @Inject MidiProvider midi;
    @Inject Event<Object> events;

    private final Map<String, String> inUse = new ConcurrentHashMap<>();

    /** Normal, also for a device whose template no longer has the function it was in. */
    public String of(String serial) {
        var function = inUse.get(serial);
        return function != null && midi.virtualDevice(serial).filter(device -> has(device.template(), function)).isPresent() ? function : TemplateControl.NORMAL;
    }

    private static boolean has(MidiTemplate template, String function) {
        return template.controls().stream().anyMatch(control -> function.equals(control.switchesTo()));
    }

    public void show(String serial, String function) {
        var device = midi.virtualDevice(serial).orElseThrow(() -> new IllegalArgumentException("No virtual device " + serial));
        if (!TemplateControl.NORMAL.equals(function) && !has(device.template(), function)) {
            throw new IllegalArgumentException("No function " + function);
        }
        if (!of(serial).equals(function)) {
            inUse.put(serial, function);
            events.fire(new VirtualFunctionEvent(serial, function));
        }
    }

    /** A button went down: one that switches to a function switches back to normal when it is pressed again. */
    void pressed(String serial, TemplateControl control) {
        var to = control.switchesTo();
        if (to != null) {
            show(serial, to.equals(of(serial)) ? TemplateControl.NORMAL : to);
        }
    }
}
