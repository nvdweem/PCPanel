package com.getpcpanel.device.provider.midi.template;

import java.util.List;

import javax.annotation.Nullable;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;

/**
 * A MIDI device template: how to recognize a controller, its controls with the MIDI messages they send and accept,
 * and the layout the UI draws it with. Stored and shared as JSON; fields this version does not know are ignored, so a
 * template from a newer version still reads. {@code setups} holds starter setups that are carried along as-is.
 */
public record MidiTemplate(int formatVersion, String id, String name, @Nullable String author,
        @Nullable String description, @Nullable MatchRule match, List<TemplateControl> controls,
        Layout layout, @Nullable List<JsonNode> setups) {
    public static final int FORMAT_VERSION = 1;

    private static final ObjectMapper MAPPER = new ObjectMapper()
            .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)
            .enable(SerializationFeature.INDENT_OUTPUT)
            .setSerializationInclusion(JsonInclude.Include.NON_NULL);

    public MidiTemplate {
        controls = controls == null ? List.of() : List.copyOf(controls);
    }

    /** Recognizes a device: a case-insensitive part of its MIDI port name. */
    public record MatchRule(@Nullable String portName) {
    }

    /** The size of the drawing, in the units the controls' rectangles use. */
    public record Layout(double width, double height) {
    }

    public record Rect(double x, double y, double w, double h, @Nullable Double rotation) {
    }

    public record TemplateControl(String id, ControlKind kind, @Nullable String label, @Nullable InputBinding input,
            List<OutputBinding> outputs, Rect rect) {
        public TemplateControl {
            outputs = outputs == null ? List.of() : List.copyOf(outputs);
        }

        public String displayLabel() {
            return label == null || label.isBlank() ? id : label;
        }
    }

    /** What a control sends; {@code step} is how far a relative control moves per tick (0–255 scale, default 4). */
    public record InputBinding(InputType type, int channel, int number, @Nullable RelativeEncoding encoding,
            @Nullable Integer step) {
    }

    /** What a control accepts; which fields apply depends on the recipe. */
    public record OutputBinding(OutputRecipe recipe, @Nullable Integer channel, @Nullable Integer number,
            @Nullable Integer on, @Nullable Integer off, @Nullable Integer blink, @Nullable Integer deviceId,
            @Nullable Integer line, @Nullable Integer offset, @Nullable Integer width, @Nullable String pattern) {
    }

    public enum ControlKind {
        fader, knob, encoder, wheel, button, touch, pad, display, segmentDisplay, led;

        /** Output only: the device shows something, nothing is sent from it. */
        public boolean outputOnly() {
            return this == display || this == segmentDisplay || this == led;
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
        mackieScribble, mackieTimecode, sysex
    }

    public static MidiTemplate read(String json) {
        try {
            return MAPPER.readValue(json, MidiTemplate.class);
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("Not a MIDI template: " + e.getOriginalMessage(), e);
        }
    }

    public String write() {
        try {
            return MAPPER.writeValueAsString(this);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }
}
