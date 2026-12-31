package com.getpcpanel.integration.volume.overlay;

import java.util.List;

import javax.annotation.Nullable;

import com.getpcpanel.device.descriptor.DeviceLayout;
import com.getpcpanel.device.provider.midi.template.MidiTemplate;
import com.getpcpanel.device.provider.pcpanel.PanelDesign;
import com.getpcpanel.util.image.ArgbImage;

/**
 * A device and what each of its controls does, for the overlay to draw.
 *
 * @param title    the device's name
 * @param subtitle the profile in use, with its bank
 * @param rows     the controls as they sit on the device, row by row
 * @param layout   where the controls are on a device drawn from a template, whose items they name; else null
 * @param template what that device is drawn from; null without a layout
 * @param design   what a PCPanel looks like, with its knobs, then its sliders, in the order of the rows; null for any other device
 * @param logo     the light in the device's logo, or null without one
 */
public record ControlMap(String title, String subtitle, List<List<Control>> rows, @Nullable DeviceLayout layout,
                         @Nullable MidiTemplate template, @Nullable PanelDesign design, @Nullable Logo logo) {
    enum Kind {
        KNOB, SLIDER, BUTTON
    }

    /**
     * @param label    what the control is called on the device
     * @param color    the color of its light, or null without one
     * @param segments a slider's light from the bottom up, for one of several colors; else empty
     * @param level    where it stands (0..1), or negative when that isn't known
     * @param icon     the picture that goes with its actions, or null
     * @param lines    what it does; empty without actions
     * @param state    why its light has its color, or null when it just has it
     * @param position its item in the layout, or null without a layout
     */
    record Control(Kind kind, String label, @Nullable String color, List<String> segments, float level, @Nullable ArgbImage icon, List<Line> lines, @Nullable State state,
                   @Nullable DeviceLayout.Item position) {
    }

    record Logo(@Nullable String color, @Nullable State state) {
    }

    /** Why a light has its color now, such as a sensor's reading. */
    record State(String text, @Nullable String color) {
    }

    /** What one way of using a control does; {@code how} is blank for the way that needs no saying. */
    record Line(String how, String text) {
    }
}
