package com.getpcpanel.device.feedback;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Supplier;

import javax.annotation.Nullable;

import org.apache.commons.lang3.StringUtils;

import com.getpcpanel.alerts.ConditionStates;
import com.getpcpanel.commands.ControlName;
import com.getpcpanel.device.Device;
import com.getpcpanel.device.DeviceHolder;
import com.getpcpanel.profile.setup.ControlIds;
import com.getpcpanel.template.CoreTemplateVariables;
import com.getpcpanel.template.LazyMap;
import com.getpcpanel.template.TemplateDoc;
import com.getpcpanel.template.TemplateNamespace;
import com.getpcpanel.template.TemplateScope;

import io.quarkus.qute.TemplateData;
import io.quarkus.runtime.annotations.RegisterForReflection;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;

/** {@code {{ panel.… }}}: this control and the others of its device, each by what its own actions control. */
@ApplicationScoped
public class PanelTemplateNamespace implements TemplateNamespace {
    @Inject DeviceHolder devices;
    @Inject MovedControls moved;
    @Inject CoreTemplateVariables core;
    @Inject Instance<ConditionStates> conditions;
    @Inject Instance<FeedbackService> feedback;

    /** The controls being worked out on this thread: one asked for again meanwhile, by a text of its own, has no value. */
    private final ThreadLocal<Set<String>> busy = ThreadLocal.withInitial(HashSet::new);

    @Override
    public String name() {
        return "panel";
    }

    @Override
    public Class<?> rootType() {
        return Root.class;
    }

    @Nullable
    @Override
    public Object root(TemplateScope scope) {
        var device = scope.serial() == null ? null : devices.getDevice(scope.serial()).orElse(null);
        return device == null ? null : new Root(this, device, scope.control());
    }

    @Nullable
    private <T> T guarded(String what, Supplier<T> read) {
        var running = busy.get();
        if (!running.add(what)) {
            return null;
        }
        try {
            return read.get();
        } finally {
            running.remove(what);
        }
    }

    /** What a control is called on the device: by its place, such as "Knob 1", not by its actions. */
    private static String label(Device device, int index) {
        var descriptor = device.descriptor();
        return descriptor.analogInputs().stream().filter(a -> a.index() == index).map(a -> a.label()).findFirst()
                         .or(() -> descriptor.digitalInputs().stream().filter(d -> d.index() == index).map(d -> d.label()).findFirst())
                         .orElse(String.valueOf(index + 1));
    }

    private static List<String> controls(Device device) {
        var ids = ControlIds.of(device.descriptor());
        var inputs = new java.util.TreeSet<Integer>();
        device.descriptor().analogInputs().forEach(a -> inputs.add(a.index()));
        device.descriptor().digitalInputs().forEach(d -> inputs.add(d.index()));
        return inputs.stream().map(ids::idOf).filter(java.util.Objects::nonNull).toList();
    }

    @TemplateData
    @RegisterForReflection
    @TemplateDoc("The controls of this device")
    public static final class Root {
        private final PanelTemplateNamespace panel;
        private final Device device;
        private final int control;

        Root(PanelTemplateNamespace panel, Device device, int control) {
            this.panel = panel;
            this.device = device;
            this.control = control;
        }

        @TemplateDoc("This control")
        @Nullable
        public ControlView getTarget() {
            return control < 0 ? null : new ControlView(panel, device, control);
        }

        @TemplateDoc("The controls of this device, by id")
        public LazyMap<ControlView> getControl() {
            var ids = ControlIds.of(device.descriptor());
            return new LazyMap<>(() -> controls(device), id -> {
                var index = ids.indexOf(id);
                return index == null ? null : new ControlView(panel, device, index);
            });
        }

        @TemplateDoc("The dial or slider that was turned last")
        @Nullable
        public ControlView getLast() {
            var last = panel.moved.last(device.getSerialNumber());
            return last.isEmpty() ? null : new ControlView(panel, device, last.getAsInt());
        }
    }

    @TemplateData
    @RegisterForReflection
    public static final class ControlView {
        private final PanelTemplateNamespace panel;
        private final Device device;
        private final int control;

        ControlView(PanelTemplateNamespace panel, Device device, int control) {
            this.panel = panel;
            this.device = device;
            this.control = control;
        }

        @TemplateDoc("What it controls, else what it is called")
        public String getName() {
            var name = read("name", () -> ControlName.of(scope().commands(), device.getSerialNumber(), control));
            return StringUtils.defaultIfBlank(name, toString());
        }

        @TemplateDoc("Its level, 0–100")
        @Nullable
        public Long getLevel() {
            return read("level", () -> panel.core.level(scope()));
        }

        @TemplateDoc("Whether what its press controls is on")
        @Nullable
        public Boolean getOn() {
            return read("on", () -> panel.feedback.get().actionState(device.getSerialNumber(), device.currentProfile(), control));
        }

        @TemplateDoc("Whether what it controls is muted")
        @Nullable
        public Boolean getMuted() {
            return read("muted", () -> panel.core.muted(scope()));
        }

        @TemplateDoc("Whether it is held down")
        public boolean isHeld() {
            return panel.feedback.get().isHeld(device.getSerialNumber(), control);
        }

        @TemplateDoc("Whether it is being turned, until a second after")
        public boolean isMoved() {
            return panel.moved.moved(device.getSerialNumber(), control);
        }

        private TemplateScope scope() {
            return panel.conditions.get().scope(device, "control:" + control);
        }

        @Nullable
        private <T> T read(String what, Supplier<T> value) {
            return panel.guarded(device.getSerialNumber() + "|" + control + "|" + what, value);
        }

        @Override
        public String toString() {
            return label(device, control);
        }
    }
}
