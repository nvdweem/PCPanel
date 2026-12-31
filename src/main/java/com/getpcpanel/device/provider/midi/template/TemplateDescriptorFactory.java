package com.getpcpanel.device.provider.midi.template;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.getpcpanel.device.descriptor.AnalogInputSpec;
import com.getpcpanel.device.descriptor.AnalogKind;
import com.getpcpanel.device.descriptor.AnalogOutputSpec;
import com.getpcpanel.device.descriptor.DeviceDescriptor;
import com.getpcpanel.device.descriptor.DeviceLayout;
import com.getpcpanel.device.descriptor.DigitalInputSpec;
import com.getpcpanel.device.descriptor.LightColorModel;
import com.getpcpanel.device.descriptor.LightGroupKind;
import com.getpcpanel.device.descriptor.LightOutputSpec;
import com.getpcpanel.device.provider.midi.template.MidiTemplate.OutputRecipe;
import com.getpcpanel.device.provider.midi.template.MidiTemplate.TemplateControl;

/**
 * Builds the descriptor of a device that runs from a template. Every control gets one index, shared by its input and
 * outputs, from a single space for all controls, so a dial and a button never share an index in the profile. The
 * indices are kept in {@code indexMap} (control id → index), which the caller persists: an existing control keeps its
 * index when the template changes, a new one gets the next free index, and a removed one keeps its entry so its
 * settings come back if it returns.
 */
public final class TemplateDescriptorFactory {
    public static final String KIND_PREFIX = "midi-template:";

    private TemplateDescriptorFactory() {
    }

    /** Gives every control of {@code template} without an index in {@code indexMap} the next free one, at least {@code floor}. */
    public static void assignIndices(MidiTemplate template, Map<String, Integer> indexMap, int floor) {
        for (var control : template.controls()) {
            indexMap.computeIfAbsent(control.id(), id -> Math.max(floor, indexMap.values().stream().mapToInt(Integer::intValue).max().orElse(-1) + 1));
        }
    }

    public static DeviceDescriptor build(String providerId, String displayName, MidiTemplate template, Map<String, Integer> indexMap) {
        assignIndices(template, indexMap, 0);
        var analog = new ArrayList<AnalogInputSpec>();
        var digital = new ArrayList<DigitalInputSpec>();
        var lights = new ArrayList<LightOutputSpec>();
        var analogOutputs = new ArrayList<AnalogOutputSpec>();
        var items = new ArrayList<DeviceLayout.Item>();
        for (var control : template.controls()) {
            int index = indexMap.get(control.id());
            var label = control.displayLabel();
            switch (control.kind()) {
                case fader, knob, encoder, wheel -> {
                    analog.add(new AnalogInputSpec(index, control.id(), label, analogKind(control), 0, 255, control.takesPress(), null));
                    if (control.takesPress()) { // pressed like a PCPanel knob: its press shares the knob's index
                        digital.add(new DigitalInputSpec(index, control.id(), label, false));
                    }
                }
                case button, touch, pad -> digital.add(new DigitalInputSpec(index, control.id(), label, true));
                default -> {
                }
            }
            light(control).ifPresent(model -> lights.add(new LightOutputSpec(index, control.id(), label, model, LightGroupKind.GENERIC, List.of())));
            if (MidiTemplateCodec.showsLevel(control)) { // a motor fader, an LED ring: what feedback writes a level to
                analogOutputs.add(new AnalogOutputSpec(index, control.id(), label, 0, 255));
            }
            var r = control.rect();
            items.add(new DeviceLayout.Item(control.id(), control.kind().name(), index, r.x(), r.y(), r.w(), r.h(), r.rotation(), label, control.icon(),
                    Boolean.TRUE.equals(control.hideLabel()), control.ringLeds(), control.buttonColor(), control.lightColor(), control.segments(),
                    control.follows() == null ? null : indexMap.get(control.follows()), control.switchesTo(), control.worksIn(),
                    !control.kind().outputOnly() && control.input() == null && control.push() == null,
                    control.kind().relative() || control.input() != null && control.input().encoding() != null,
                    MidiTemplateCodec.textLines(control), control.inLight()));
        }
        var decorations = new ArrayList<DeviceLayout.Decoration>();
        var printed = template.layout().decorations();
        for (int i = 0; i < printed.size(); i++) {
            var d = printed.get(i);
            var r = d.rect();
            decorations.add(new DeviceLayout.Decoration(d.kind().name(), i, r.x(), r.y(), r.w(), r.h(), r.rotation(), d.text(), d.color(),
                    d.image() == null ? null : Integer.toHexString(d.image().hashCode()), d.size(), d.align()));
        }
        var layout = new DeviceLayout(template.layout().width(), template.layout().height(), List.copyOf(items), decorations, functions(template));
        return new DeviceDescriptor(providerId, KIND_PREFIX + template.id(), displayName, List.copyOf(analog), List.copyOf(digital),
                List.copyOf(lights), List.copyOf(analogOutputs), null, layout);
    }

    /**
     * The functions the device switches between, normal first; none when no button switches it. A function is named after
     * the button that makes it, and normal after a button that switches back to it (Layer A), else "Normal".
     */
    static List<DeviceLayout.Function> functions(MidiTemplate template) {
        var made = template.functions();
        if (made.isEmpty()) {
            return List.of();
        }
        var normalName = template.controls().stream().filter(c -> TemplateControl.NORMAL.equals(c.switchesTo()))
                .findFirst().map(TemplateControl::displayLabel).orElse("Normal");
        var out = new ArrayList<DeviceLayout.Function>();
        out.add(new DeviceLayout.Function(TemplateControl.NORMAL, normalName));
        template.controls().stream().filter(TemplateControl::definesFunction)
                .forEach(c -> out.add(new DeviceLayout.Function(c.id(), c.displayLabel())));
        return out;
    }

    private static AnalogKind analogKind(TemplateControl control) {
        return switch (control.kind()) {
            case fader -> AnalogKind.SLIDER;
            case encoder, wheel -> AnalogKind.ENCODER;
            default -> AnalogKind.KNOB;
        };
    }

    private static Optional<LightColorModel> light(TemplateControl control) {
        for (var output : control.outputs()) {
            if (output.recipe() == OutputRecipe.noteLed) {
                return Optional.of(LightColorModel.MONOCHROME);
            }
            if (output.recipe() == OutputRecipe.ccValue && output.on() != null) {
                return Optional.of(LightColorModel.MONOCHROME);
            }
            if (control.kind() == MidiTemplate.ControlKind.led && (output.recipe() == OutputRecipe.ccValue || output.recipe() == OutputRecipe.sysex)) {
                return Optional.of(LightColorModel.SCALAR_0_254);
            }
        }
        return Optional.empty();
    }
}
