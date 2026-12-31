package com.getpcpanel.device.provider.midi.template;

import java.util.List;

import javax.annotation.Nullable;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.getpcpanel.device.descriptor.DeviceLayout;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.json.JsonMapper;

/**
 * A MIDI device template: how to recognize a controller, its controls with the MIDI messages they send and accept,
 * and the layout the UI draws it with. Stored and shared as JSON; fields this version does not know are ignored, so a
 * template from a newer version still reads. {@code setups} holds starter setups that are carried along as-is.
 * {@code mackieStrip} is for a device that shows one Mackie channel strip at a time, whichever of its 0–7 is selected, and
 * selects another by itself: the strip its controls are described for, which is kept selected.
 */
public record MidiTemplate(int formatVersion, String id, String name, @Nullable String author,
        @Nullable String description, @Nullable MatchRule match, List<TemplateControl> controls,
        Layout layout, @Nullable List<JsonNode> setups, @Nullable Integer mackieStrip) {
    public static final int FORMAT_VERSION = 1;

    private static final ObjectMapper MAPPER = JsonMapper.builderWithJackson2Defaults()
            .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .enable(SerializationFeature.INDENT_OUTPUT)
            .changeDefaultPropertyInclusion(i -> i.withValueInclusion(JsonInclude.Include.NON_NULL).withContentInclusion(JsonInclude.Include.NON_NULL))
            .build();

    public MidiTemplate {
        controls = controls == null ? List.of() : List.copyOf(controls);
    }

    public MidiTemplate(int formatVersion, String id, String name, @Nullable String author, @Nullable String description,
            @Nullable MatchRule match, List<TemplateControl> controls, Layout layout, @Nullable List<JsonNode> setups) {
        this(formatVersion, id, name, author, description, match, controls, layout, setups, null);
    }

    /** Recognizes a device: a case-insensitive part of its MIDI port name. */
    public record MatchRule(@Nullable String portName) {
    }

    /**
     * The size of the drawing, in the units the controls' rectangles use, and what is printed on the device around its
     * controls ({@code decorations}, drawn under them).
     */
    public record Layout(double width, double height, @Nullable List<Decoration> decorations) {
        public Layout {
            decorations = decorations == null ? List.of() : List.copyOf(decorations);
        }

        public Layout(double width, double height) {
            this(width, height, null);
        }
    }

    /**
     * Something printed on the device that is not a control: a {@code text} label, or an {@code image}, a picture
     * embedded as a {@code data:image/…;base64,} URL.
     * {@code color} is {@code #RRGGBB}. A text's {@code size} is its height in layout units (without one it fills its
     * rectangle's height) and {@code align} is {@code start}, {@code center} (the default) or {@code end}.
     */
    public record Decoration(DecorationKind kind, Rect rect, @Nullable String text, @Nullable String color, @Nullable String image,
            @Nullable Double size, @Nullable String align) {
        public Decoration(DecorationKind kind, Rect rect, @Nullable String text, @Nullable String color, @Nullable String image) {
            this(kind, rect, text, color, image, null, null);
        }
    }

    public enum DecorationKind {
        text, image
    }

    public record Rect(double x, double y, double w, double h, @Nullable Double rotation) {
    }

    /**
     * {@code icon}: the name of an icon the device's picture shows instead of the label (play, rewind, chevron-up, …).
     * {@code push}: what pressing a knob, encoder or wheel sends; the press runs the control's press actions, as a PCPanel
     * knob's does. {@code hideLabel}: the picture shows the control's shape without its name or icon. {@code ringLeds}: how
     * many LEDs the picture draws in a knob's, encoder's or wheel's ring (11 without it). {@code buttonColor}: the color of the
     * control itself, as it looks unlit; {@code lightColor}: the color its light shows when lit (both {@code #RRGGBB}); of a display
     * they are its background and its text, and {@code inLight} is what those are in the app's light theme (without it a display
     * with colors of its own keeps them, and one without gets the light defaults).
     * A meter has {@code segments} LEDs (else 8) and {@code follows} names the control whose actions it meters by default.
     *
     * <p>A device can switch its controls to a second function by itself (the X-TOUCH ONE's Master, Layer A and B). A button
     * that does names it in {@code switchesTo}: {@link #NORMAL}, or the id of a button whose {@code switchesTo} is its own id,
     * which makes a function named after that button. Pressed again, a button that switches to a function switches back to
     * normal. {@code worksIn} is the function a control belongs to, {@link #NORMAL} or such an id; without it the control
     * works in every function.
     *
     * <p>{@code pressable}: a knob, encoder or wheel that is pressed too, whether or not the template says what that sends.
     */
    public record TemplateControl(String id, ControlKind kind, @Nullable String label, @Nullable InputBinding input,
            List<OutputBinding> outputs, Rect rect, @Nullable String icon, @Nullable InputBinding push, @Nullable Boolean hideLabel,
            @Nullable Integer ringLeds, @Nullable String buttonColor, @Nullable String lightColor, @Nullable Integer segments,
            @Nullable String follows, @Nullable String switchesTo, @Nullable String worksIn,
            @Nullable DeviceLayout.DisplayColors inLight, @Nullable Boolean pressable) {
        /** The function a device is in when none of its buttons has switched it. */
        public static final String NORMAL = "normal";

        public TemplateControl {
            outputs = outputs == null ? List.of() : List.copyOf(outputs);
        }

        public TemplateControl(String id, ControlKind kind, @Nullable String label, @Nullable InputBinding input, List<OutputBinding> outputs, Rect rect) {
            this(id, kind, label, input, outputs, rect, null, null, null, null, null, null, null, null, null, null, null, null);
        }

        public TemplateControl(String id, ControlKind kind, @Nullable String label, @Nullable InputBinding input, List<OutputBinding> outputs, Rect rect,
                @Nullable String icon) {
            this(id, kind, label, input, outputs, rect, icon, null, null, null, null, null, null, null, null, null, null, null);
        }

        public TemplateControl(String id, ControlKind kind, @Nullable String label, @Nullable InputBinding input, List<OutputBinding> outputs, Rect rect,
                @Nullable String icon, @Nullable InputBinding push) {
            this(id, kind, label, input, outputs, rect, icon, push, null, null, null, null, null, null, null, null, null, null);
        }

        public String displayLabel() {
            return label == null || label.isBlank() ? id : label;
        }

        /** Whether a knob, encoder or wheel is pressed too: it has press actions next to its turns. */
        public boolean takesPress() {
            return push != null || Boolean.TRUE.equals(pressable);
        }

        /** Whether this button makes a function of its own, named after it. */
        public boolean definesFunction() {
            return id.equals(switchesTo);
        }
    }

    /** The ids of the functions the template's buttons make, besides {@link TemplateControl#NORMAL}, in the template's order. */
    public List<String> functions() {
        return controls.stream().filter(TemplateControl::definesFunction).map(TemplateControl::id).toList();
    }

    /**
     * What a control sends; {@code step} is how far a relative control moves per tick (0–255 scale, default 4), and
     * {@code reversed} swaps its directions, for a device that sends its encoding's "down" when turned clockwise.
     */
    public record InputBinding(InputType type, int channel, int number, @Nullable RelativeEncoding encoding,
            @Nullable Integer step, @Nullable Boolean reversed) {
    }

    /**
     * What a control accepts; which fields apply depends on the recipe. {@code timeFormat} is how a display writes a time in
     * its text: {@code HH}, {@code mm} and {@code ss}, with colons or points where the display has them ({@code HH:mm:ss}).
     * Spaces around it are 7-segment digits, which give the time a fixed place among them.
     */
    public record OutputBinding(OutputRecipe recipe, @Nullable Integer channel, @Nullable Integer number,
            @Nullable Integer on, @Nullable Integer off, @Nullable Integer blink, @Nullable Integer deviceId,
            @Nullable Integer line, @Nullable Integer offset, @Nullable Integer width, @Nullable String pattern,
            @Nullable String timeFormat) {
    }

    public enum ControlKind {
        fader, knob, encoder, wheel, button, touch, pad, display, segmentDisplay, led,
        /** A row of LEDs showing an audio level. */
        meter;

        /** Output only: the device shows something, nothing is sent from it. */
        public boolean outputOnly() {
            return this == display || this == segmentDisplay || this == led || this == meter;
        }

        public boolean relative() {
            return this == encoder || this == wheel;
        }

        public boolean digital() {
            return this == button || this == touch || this == pad;
        }
    }

    public enum InputType {
        cc, cc14, pitchBend, note, ccButton, programChange
    }

    public enum RelativeEncoding {
        /** 1–63 up, 65–127 down (Mackie). */
        signMagnitude,
        /** 1–63 up, 127 down by 1 to 65 down by 63. */
        twosComplement,
        /** 64 + n up, 64 − n down. */
        binaryOffset
    }

    public enum OutputRecipe {
        sameAsInput, noteLed, ccValue,
        /** A Mackie V-Pot LED ring: CC {@code number}, filled from the left, positions 1–11. */
        mackieRing,
        mackieScribble, mackieTimecode,
        /** A Mackie channel meter: channel pressure, strip {@code number} (0–7) in the high nibble, level 0–12 in the low one. */
        mackieMeter,
        /**
         * A meter of which the device lights one LED at a time: CC {@code number}, 0 for none and 127 for the last, the LEDs
         * evenly between. The lit ones are sent in turn, fast enough to look like a bar.
         */
        ccMeter,
        sysex
    }

    public static MidiTemplate read(String json) {
        try {
            return MAPPER.readValue(json, MidiTemplate.class);
        } catch (JacksonException e) {
            throw new IllegalArgumentException("Not a MIDI template: " + e.getOriginalMessage(), e);
        }
    }

    public String write() {
        try {
            return MAPPER.writeValueAsString(this);
        } catch (JacksonException e) {
            throw new IllegalStateException(e);
        }
    }
}
