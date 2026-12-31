package com.getpcpanel.integration.volume.overlay;

import java.util.List;

import javax.annotation.Nullable;

import com.getpcpanel.device.descriptor.DeviceLayout;
import com.getpcpanel.util.image.ArgbImage;

/**
 * A device and what each of its controls does, for the overlay to draw.
 *
 * @param title    the device's name
 * @param subtitle the profile in use, with its bank
 * @param rows     the controls as they sit on the device, row by row
 * @param layout   the device's picture for one drawn from a template, whose items the controls name; else null
 * @param logo     whether the device has its name on it as a light, as a PCPanel Pro
 */
public record ControlMap(String title, String subtitle, List<List<Control>> rows, @Nullable DeviceLayout layout, boolean logo) {
    enum Kind {
        KNOB, SLIDER, BUTTON
    }

    /**
     * @param label    what the control is called on the device
     * @param color    the color of its light, or null without one
     * @param level    where it stands (0..1), or negative when that isn't known
     * @param icon     the picture that goes with its actions, or null
     * @param lines    what it does; empty without actions
     * @param position its item in the layout, or null without a layout
     */
    record Control(Kind kind, String label, @Nullable String color, float level, @Nullable ArgbImage icon, List<Line> lines, @Nullable DeviceLayout.Item position) {
    }

    /** What one way of using a control does; {@code how} is blank for the way that needs no saying. */
    record Line(String how, String text) {
    }
}
