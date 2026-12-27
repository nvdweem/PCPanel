package com.getpcpanel.template;

import com.getpcpanel.commands.ControlName;
import java.io.File;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import javax.annotation.Nullable;

import org.apache.commons.lang3.StringUtils;

import com.getpcpanel.commands.DialValue;
import com.getpcpanel.commands.command.DialAction;
import com.getpcpanel.commands.command.LevelReadable;
import com.getpcpanel.commands.curve.CurveService;
import com.getpcpanel.device.Device;
import com.getpcpanel.device.DeviceHolder;
import com.getpcpanel.integration.volume.choose.ChooseAppService;
import com.getpcpanel.integration.volume.mutecolor.MuteStateResolver;
import com.getpcpanel.integration.volume.platform.ISndCtrl;
import com.getpcpanel.integration.volume.platform.AudioSession;
import com.getpcpanel.profile.BaseLayerService;
import com.getpcpanel.profile.setup.ControlIds;

import io.quarkus.arc.All;
import io.quarkus.qute.TemplateData;
import io.quarkus.runtime.annotations.RegisterForReflection;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;
import lombok.extern.log4j.Log4j2;

/** The variables every template has, whatever integration its control drives. */
@Log4j2
@ApplicationScoped
public class CoreTemplateVariables {
    /** The variables with what each holds; {@code value} depends on where the template is. */
    static final Map<String, Class<?>> TYPES = Map.of("value", Object.class, "percent", Long.class, "raw", Integer.class, "name", String.class, "muted", Boolean.class,
            "device", DeviceView.class, "profile", String.class, "control", ControlView.class, "focusApp", FocusAppView.class);
    public static final Set<String> NAMES = TYPES.keySet();

    @Inject
    DeviceHolder devices;
    @Inject
    @All
    List<MuteStateResolver> muteResolvers;
    @Inject
    Instance<ISndCtrl> sndCtrl;
    @Inject
    Instance<BaseLayerService> baseLayer;
    @Inject
    Instance<CurveService> curves;
    @Inject
    Instance<ChooseAppService> chooseApp;

    @Nullable
    Object get(String name, TemplateScope scope) {
        return switch (name) {
            case "value" -> scope.value();
            case "percent" -> percent(scope);
            case "raw" -> scope.dial() == null || scope.dial().steps() != null ? null : scope.dial().value(); // a wheel has no position
            case "name" -> scope.name() != null ? scope.name().get() : ControlName.of(scope.commands(), scope.serial(), scope.control());
            case "muted" -> muted(scope);
            case "device" -> device(scope).map(DeviceView::new).orElse(null);
            case "profile" -> device(scope).map(d -> d.currentProfile().getName()).orElse(null);
            case "control" -> device(scope).map(d -> ControlView.of(d, scope)).orElse(null);
            case "focusApp" -> focusApp(scope);
            default -> null;
        };
    }

    /** Where a control stands, 0–100, while it isn't being turned. */
    @Nullable
    public Long level(TemplateScope scope) {
        return standing(scope);
    }

    /** Where the control stands, 0–100, also while it isn't turned: for a control that sends steps, the level its steps set, not a position. */
    @Nullable
    private Long percent(TemplateScope scope) {
        var dial = scope.dial();
        if (dial == null) {
            return scope.button() ? null : standing(scope);
        }
        if (dial.steps() != null) {
            var level = dial.stepLevel(scope.commands());
            return level == null ? null : (long) Math.round(level * 100f);
        }
        return (long) Math.round(dial.shown(scope.commands(), 0f, 100f));
    }

    /** Where a dial that isn't being turned stands: the level its actions read back, else what its position gives. */
    @Nullable
    private Long standing(TemplateScope scope) {
        if (scope.serial() == null || scope.control() < 0) {
            return null;
        }
        if (scope.commands() != null) {
            for (var command : scope.commands().getCommands()) {
                var level = command instanceof DialAction && command instanceof LevelReadable readable ? readable.readLevel(scope.serial(), scope.control()) : null;
                if (level != null) {
                    return (long) Math.round(level * 100);
                }
            }
        }
        var device = device(scope).filter(d -> d.hasKnobRotation(scope.control()) && !d.sendsSteps(scope.control())).orElse(null);
        if (device == null || !baseLayer.isResolvable() || !curves.isResolvable()) {
            return null;
        }
        var settings = baseLayer.get().effectiveKnobSetting(scope.serial(), device.currentProfile(), scope.control());
        return (long) Math.round(new DialValue(curves.get().calculatorFor(settings), device.getKnobRotation(scope.control())).shown(scope.commands(), 0f, 100f));
    }

    private Optional<Device> device(TemplateScope scope) {
        return scope.serial() == null ? Optional.empty() : devices.getDevice(scope.serial());
    }

    /** Whether what a control's actions control is muted; null when none of them has a mute. */
    @Nullable
    public Boolean muted(TemplateScope scope) {
        if (scope.commands() == null) {
            return null;
        }
        for (var resolver : muteResolvers) {
            try {
                var result = resolver.resolve(scope.commands(), MuteStateResolver.FOLLOW);
                if (result.isPresent()) {
                    return result.get();
                }
            } catch (RuntimeException e) {
                log.debug("Mute resolver {} failed for a template", resolver.getClass().getSimpleName(), e);
            }
        }
        return null;
    }

    @Nullable
    private FocusAppView focusApp(TemplateScope scope) {
        if (!sndCtrl.isResolvable()) {
            return null;
        }
        var snd = sndCtrl.get();
        var app = snd.getFocusApplication();
        if (StringUtils.isBlank(app)) {
            return null;
        }
        var file = new File(app).getName();
        var session = snd.getAllSessions().stream()
                         .filter(s -> s.matches(app) || s.executable() != null && file.equalsIgnoreCase(s.executable().getName()))
                         .findFirst().orElse(null);
        return new FocusAppView(StringUtils.removeEndIgnoreCase(file, ".exe"), session, onDial(scope));
    }

    /** Whether the focused app is on a dial of the device, by the dial's id. */
    private LazyMap<Boolean> onDial(TemplateScope scope) {
        var dials = new LinkedHashMap<String, Integer>();
        device(scope).ifPresent(device -> {
            var ids = ControlIds.of(device.descriptor());
            device.descriptor().analogInputs().forEach(input -> {
                var id = ids.idOf(input.index());
                if (id != null) {
                    dials.put(id, input.index());
                }
            });
        });
        return LazyMap.of(dials, id -> chooseApp.isResolvable() && chooseApp.get().isFocusedAppOn(scope.serial(), dials.get(id)));
    }

    /** The focused application: its name, and its volume and mute when it plays audio. */
    @TemplateData
    @RegisterForReflection
    public static final class FocusAppView {
        private final String name;
        @Nullable private final AudioSession session;
        private final LazyMap<Boolean> onDial;

        FocusAppView(String name, @Nullable AudioSession session, LazyMap<Boolean> onDial) {
            this.name = name;
            this.session = session;
            this.onDial = onDial;
        }

        @TemplateDoc("Name")
        public String getName() {
            return name;
        }

        @TemplateDoc("Volume, 0–100; empty when it plays no audio")
        @Nullable
        public Long getVolume() {
            return session == null ? null : (long) Math.round(session.volume() * 100);
        }

        @TemplateDoc("Muted; empty when it plays no audio")
        @Nullable
        public Boolean getMuted() {
            return session == null ? null : session.muted();
        }

        @TemplateDoc("Whether a dial or slider of this device controls it, by control")
        public LazyMap<Boolean> getOnDial() {
            return onDial;
        }

        @Override
        public String toString() {
            return name;
        }
    }

    @TemplateData
    @RegisterForReflection
    public static final class DeviceView {
        private final Device device;

        DeviceView(Device device) {
            this.device = device;
        }

        @TemplateDoc("Name")
        public String getName() {
            return device.getDisplayName();
        }

        @TemplateDoc("Serial number")
        public String getSerial() {
            return device.getSerialNumber();
        }

        @TemplateDoc("Device kind")
        public String getKind() {
            return device.descriptor().displayName();
        }

        @Override
        public String toString() {
            return getName();
        }
    }

    @TemplateData
    @RegisterForReflection
    public record ControlView(@TemplateDoc("Label") String label, @TemplateDoc("Index") int index, @TemplateDoc("knob, slider or button") String kind) {
        static ControlView of(Device device, TemplateScope scope) {
            var descriptor = device.descriptor();
            if (scope.button()) {
                var label = descriptor.digitalInputs().stream().filter(d -> d.index() == scope.control()).map(d -> d.label()).findFirst().orElse("B" + (scope.control() + 1));
                return new ControlView(label, scope.control(), "button");
            }
            var input = descriptor.analogInputs().stream().filter(a -> a.index() == scope.control()).findFirst();
            var label = input.map(a -> a.label()).orElse("K" + (scope.control() + 1));
            var kind = input.map(a -> a.kind().name().toLowerCase(java.util.Locale.ROOT)).orElse("knob");
            return new ControlView(label, scope.control(), kind);
        }

        @Override
        public String toString() {
            return label;
        }
    }
}
