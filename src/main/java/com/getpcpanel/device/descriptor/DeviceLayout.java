package com.getpcpanel.device.descriptor;

import java.util.List;

import javax.annotation.Nullable;

/**
 * Where a device's controls sit on its picture, in the units of {@code width} × {@code height}. Each item names its
 * control, its kind (as a template names it: fader, knob, encoder, wheel, button, touch, pad, display, segmentDisplay,
 * led), the index its input or output has in the descriptor, optionally an icon the picture shows instead of the label,
 * whether the picture shows neither ({@code hideLabel}), how many LEDs a ring around it has ({@code ringLeds}), its own color unlit ({@code buttonColor}), its light's
 * color lit ({@code lightColor}) a meter's LEDs ({@code segments}) and the index of
 * the control whose level it shows by default ({@code follows}). {@code decorations} is what is printed around the controls.
 */
public record DeviceLayout(double width, double height, List<Item> items, @Nullable List<Decoration> decorations) {
    public DeviceLayout {
        decorations = decorations == null ? List.of() : List.copyOf(decorations);
    }

    public DeviceLayout(double width, double height, List<Item> items) {
        this(width, height, items, null);
    }

    public record Item(String controlId, String kind, int index, double x, double y, double w, double h,
                       @Nullable Double rotation, String label, @Nullable String icon, boolean hideLabel, @Nullable Integer ringLeds,
                       @Nullable String buttonColor, @Nullable String lightColor, @Nullable Integer segments,
                       @Nullable Integer follows) {
        public Item(String controlId, String kind, int index, double x, double y, double w, double h, @Nullable Double rotation, String label) {
            this(controlId, kind, index, x, y, w, h, rotation, label, null, false, null, null, null, null, null);
        }

        public Item(String controlId, String kind, int index, double x, double y, double w, double h, @Nullable Double rotation, String label,
                @Nullable String icon) {
            this(controlId, kind, index, x, y, w, h, rotation, label, icon, false, null, null, null, null, null);
        }
    }

    /**
     * A text label or picture printed on the device (kind {@code text} or {@code image}). A picture's bytes stay in its template: {@code index} is the decoration's place in
     * the template's list, where the drawing reads it from, so a device's saved layout stays small; {@code picture} is a
     * fingerprint of those bytes, which changes when the picture does. A text's {@code size} is its height in layout units
     * (null: its rectangle's) and {@code align} start, center or end.
     */
    public record Decoration(String kind, int index, double x, double y, double w, double h, @Nullable Double rotation,
                             @Nullable String text, @Nullable String color, @Nullable String picture, @Nullable Double size,
                             @Nullable String align) {
    }
}
