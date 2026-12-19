package com.getpcpanel.device.descriptor;

import java.util.List;

import javax.annotation.Nullable;

/**
 * Where a device's controls sit on its picture, in the units of {@code width} × {@code height}. Each item names its
 * control, its kind (as a template names it: fader, knob, encoder, wheel, button, touch, pad, display, segmentDisplay,
 * led) and the index its input or output has in the descriptor.
 */
public record DeviceLayout(double width, double height, List<Item> items) {
    public record Item(String controlId, String kind, int index, double x, double y, double w, double h,
                       @Nullable Double rotation, String label) {
    }
}
