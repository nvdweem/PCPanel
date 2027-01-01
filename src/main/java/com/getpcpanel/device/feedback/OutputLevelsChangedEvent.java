package com.getpcpanel.device.feedback;

import java.util.Map;

/**
 * What a device's outputs show now, fired when one of them changes: its level outputs (LED rings, motor faders) by output
 * index on the 0–255 scale, its lit lights by output index, {@code on} or {@code blink} (an unlit light is absent), and what
 * its displays show and its buttons have on them by output index (a button as its template has it is absent).
 * Fired under the device's lock, in the order the outputs were sent: an observer must not block.
 */
public record OutputLevelsChangedEvent(String serial, Map<Integer, Integer> levels, Map<Integer, String> lights, Map<Integer, ShownText> texts,
        Map<Integer, ControlFace> faces) {
    public OutputLevelsChangedEvent {
        levels = Map.copyOf(levels);
        lights = Map.copyOf(lights);
        texts = Map.copyOf(texts);
        faces = Map.copyOf(faces);
    }

    public OutputLevelsChangedEvent(String serial, Map<Integer, Integer> levels) {
        this(serial, levels, Map.of(), Map.of(), Map.of());
    }
}
