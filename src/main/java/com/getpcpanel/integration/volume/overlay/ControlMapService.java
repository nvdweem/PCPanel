package com.getpcpanel.integration.volume.overlay;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

import javax.annotation.Nullable;

import org.apache.commons.lang3.StringUtils;

import com.getpcpanel.commands.Commands;
import com.getpcpanel.commands.IconService;
import com.getpcpanel.commands.PCPanelControlEvent;
import com.getpcpanel.device.Device;
import com.getpcpanel.device.DeviceHolder;
import com.getpcpanel.device.descriptor.AnalogInputSpec;
import com.getpcpanel.device.descriptor.AnalogKind;
import com.getpcpanel.device.descriptor.DeviceDescriptor;
import com.getpcpanel.device.descriptor.DeviceLayout;
import com.getpcpanel.device.descriptor.LightGroupKind;
import com.getpcpanel.device.provider.midi.template.MidiTemplate;
import com.getpcpanel.device.provider.midi.template.MidiTemplateRegistry;
import com.getpcpanel.device.provider.midi.template.TemplateDescriptorFactory;
import com.getpcpanel.device.provider.pcpanel.DeviceCommunicationHandler.ButtonPressEvent;
import com.getpcpanel.device.provider.pcpanel.DeviceScanner.DeviceDisconnectedEvent;
import com.getpcpanel.device.provider.pcpanel.DeviceType;
import com.getpcpanel.device.provider.pcpanel.PanelDesign;
import com.getpcpanel.device.provider.pcpanel.ProVisualColorsService;
import com.getpcpanel.integration.volume.overlay.ControlMap.Control;
import com.getpcpanel.integration.volume.overlay.ControlMap.Kind;
import com.getpcpanel.integration.volume.overlay.ControlMap.Line;
import com.getpcpanel.integration.volume.overlay.ControlMap.Logo;
import com.getpcpanel.profile.BankChangedEvent;
import com.getpcpanel.profile.BaseLayerService;
import com.getpcpanel.profile.Profile;
import com.getpcpanel.profile.ProfileSwitchedEvent;
import com.getpcpanel.profile.SaveService;
import com.getpcpanel.shortcuts.ShortcutPressEvent;
import com.getpcpanel.template.TemplateScope;
import com.getpcpanel.template.TemplateService;

import jakarta.annotation.Priority;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Inject;
import lombok.extern.log4j.Log4j2;
import one.util.streamex.StreamEx;

/** Shows a device on the screen with what each of its controls does now: in the profile and bank in use, the base layer included. */
@Log4j2
@ApplicationScoped
public class ControlMapService {
    /** Knobs in a row on a device that doesn't say where its controls are. */
    private static final int ROW = 5;
    private static final long FOLLOW_MS = 1000;

    @Inject SaveService save;
    @Inject DeviceHolder devices;
    @Inject BaseLayerService baseLayer;
    @Inject IconService icons;
    @Inject TemplateService templates;
    @Inject Overlay overlay;
    @Inject LightReason reasons;
    @Inject MidiTemplateRegistry drawings;
    @Inject ProVisualColorsService proColors;
    /** Keeps what the lights show up to date while the controls are on the screen. */
    private final AtomicBoolean following = new AtomicBoolean();

    private record Button(String serial, int index) {
    }

    private final Set<Button> down = new HashSet<>();
    @Nullable private String shownFor;
    @Nullable private Button shownWhile;
    @Nullable private volatile ControlMap shown;

    /**
     * Shows the device, or hides it when it shows already.
     *
     * @param whileHeld until the button comes up. A press that is only decided once the button is up (it has a hold or
     *                  double press action too) shows it for {@code visible} instead; keys that are up already show nothing
     * @param size      how large, compared to usual
     * @param visible   how long; null for until the next press
     */
    public void toggle(String serial, int button, boolean whileHeld, float size, @Nullable Duration visible) {
        var pressed = new Button(serial, button);
        synchronized (this) {
            if (whileHeld && button == PCPanelControlEvent.SHORTCUT && !down.contains(pressed)) {
                return; // a short press is told together with its release
            }
            if (!whileHeld && serial.equals(shownFor) && overlay.isMapShowing()) {
                hide();
                return;
            }
        }
        var map = of(serial);
        if (map == null) {
            return;
        }
        synchronized (this) {
            shownWhile = whileHeld && down.contains(pressed) ? pressed : null;
            shownFor = serial;
            shown = map;
            overlay.showMap(map, size, shownWhile == null ? visible : null);
        }
        follow();
    }

    private void follow() {
        if (following.compareAndSet(false, true)) {
            var thread = new Thread(() -> {
                try {
                    while (overlay.isMapShowing()) {
                        Thread.sleep(FOLLOW_MS);
                        String serial;
                        synchronized (this) {
                            serial = shownFor;
                        }
                        if (serial != null) {
                            refresh(serial);
                        }
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } finally {
                    following.set(false);
                }
            }, "control-map");
            thread.setDaemon(true);
            thread.start();
        }
    }

    private synchronized void hide() {
        shownFor = null;
        shownWhile = null;
        overlay.hideMap();
    }

    /** Before {@code InputInterpreter} runs the press, which asks whether the button is down. */
    synchronized void onButton(@Observes @Priority(1) ButtonPressEvent event) {
        onPress(new Button(event.serialNum(), event.button()), event.pressed());
    }

    synchronized void onShortcut(@Observes ShortcutPressEvent event) {
        onPress(new Button(event.serial(), PCPanelControlEvent.SHORTCUT), event.pressed());
    }

    private void onPress(Button button, boolean pressed) {
        if (pressed) {
            down.add(button);
        } else if (down.remove(button) && button.equals(shownWhile)) {
            hide();
        }
    }

    synchronized void onDisconnected(@Observes DeviceDisconnectedEvent event) {
        down.removeIf(button -> button.serial().equals(event.serialNum()));
        if (event.serialNum().equals(shownFor)) {
            hide();
        }
    }

    void onBankChanged(@Observes BankChangedEvent event) {
        refresh(event.serial());
    }

    void onProfileSwitched(@Observes ProfileSwitchedEvent event) {
        refresh(event.serial());
    }

    private void refresh(String serial) {
        synchronized (this) {
            if (!serial.equals(shownFor) || !overlay.isMapShowing()) {
                return;
            }
        }
        try {
            var map = of(serial);
            if (map != null && !map.equals(shown)) {
                shown = map;
                overlay.updateMap(map);
            }
        } catch (RuntimeException e) { // the switch itself must go on
            log.warn("The controls on the screen could not follow the profile or bank", e);
        }
    }

    /** What the device's controls do now; null for a device that isn't connected. */
    @Nullable
    ControlMap of(String serial) {
        var device = devices.getDevice(serial).orElse(null);
        var profile = save.getProfile(serial).orElse(null);
        if (device == null || profile == null || device.descriptor() == null) {
            return null;
        }
        var bank = baseLayer.activeBankName(serial, profile);
        var subtitle = StringUtils.isBlank(bank) ? profile.getName() : profile.getName() + "  ·  " + bank;
        var template = template(device.descriptor());
        var layout = template == null ? null : device.descriptor().layout();
        var rows = layout == null ? rows(device, profile) : List.of(placed(device, profile, layout));
        return new ControlMap(StringUtils.defaultString(device.getDisplayName()), StringUtils.defaultString(subtitle), rows, layout, template,
                PanelDesign.of(device.descriptor().deviceKindId()), logo(device));
    }

    @Nullable
    private MidiTemplate template(DeviceDescriptor descriptor) {
        var kind = StringUtils.defaultString(descriptor.deviceKindId());
        return descriptor.layout() == null || !kind.startsWith(TemplateDescriptorFactory.KIND_PREFIX) ? null
                : drawings.find(kind.substring(TemplateDescriptorFactory.KIND_PREFIX.length())).orElse(null);
    }

    /** A color, or null for a light that is off or whose color moves. */
    @Nullable
    private static String color(@Nullable String color) {
        return color == null || !color.startsWith("#") ? null : color;
    }

    @Nullable
    private Logo logo(Device device) {
        if (StreamEx.of(device.descriptor().lightOutputs()).noneMatch(light -> light.group() == LightGroupKind.LOGO)) {
            return null;
        }
        var state = reasons.of(device, LightReason.LOGO, false);
        return new Logo(state != null && state.color() != null ? state.color() : color(proColors.resolve(device).logoColor()), state);
    }

    private List<List<Control>> rows(Device device, Profile profile) {
        var knobs = new ArrayList<Control>();
        var sliders = new ArrayList<Control>();
        for (var input : device.descriptor().analogInputs()) {
            var slider = input.kind() == AnalogKind.SLIDER;
            (slider ? sliders : knobs).add(control(device, profile, slider ? Kind.SLIDER : Kind.KNOB, input.index(), input.label(), input.hasButton(), null));
        }
        var turned = StreamEx.of(device.descriptor().analogInputs()).filter(AnalogInputSpec::hasButton).map(AnalogInputSpec::index).toSet();
        var buttons = StreamEx.of(device.descriptor().digitalInputs()).filter(b -> !turned.contains(b.index()))
                              .map(b -> control(device, profile, Kind.BUTTON, b.index(), b.label(), true, null)).toList();
        var rows = new ArrayList<>(StreamEx.ofSubLists(knobs, ROW).toList());
        rows.addAll(StreamEx.ofSubLists(sliders, Integer.MAX_VALUE).toList());
        rows.addAll(StreamEx.ofSubLists(buttons, ROW + 1).toList());
        return rows;
    }

    /** The controls of a drawn device that do something, from its top left to its bottom right. */
    private List<Control> placed(Device device, Profile profile, DeviceLayout layout) {
        var analog = StreamEx.of(device.descriptor().analogInputs()).toMap(AnalogInputSpec::index, input -> input);
        return StreamEx.of(layout.items())
                       .filter(item -> ControlMapRenderer.isInput(item.kind()))
                       .map(item -> {
                           var input = switch (item.kind()) {
                               case "button", "touch", "pad" -> null;
                               default -> analog.get(item.index());
                           };
                           var kind = input == null ? Kind.BUTTON : "fader".equals(item.kind()) ? Kind.SLIDER : Kind.KNOB;
                           return control(device, profile, kind, item.index(), item.label(), input == null || input.hasButton(), item);
                       })
                       .filter(control -> !control.lines().isEmpty())
                       // rows by their middle, a little apart still counting as one
                       .sorted(Comparator.<Control>comparingLong(c -> Math.round((c.position().y() + Math.min(c.position().h(), c.position().w()) / 2) / (layout.height() / 25)))
                                         .thenComparingDouble(c -> c.position().x()))
                       .toList();
    }

    private Control control(Device device, Profile profile, Kind kind, int index, String label, boolean presses, @Nullable DeviceLayout.Item position) {
        var serial = device.getSerialNumber();
        var setting = baseLayer.effectiveKnobSetting(serial, profile, index);
        var lines = new ArrayList<Line>();
        OverlaySlot first = null;
        Commands shown = null;
        for (var slot : OverlaySlot.values()) {
            if (slot == OverlaySlot.TURN ? kind == Kind.BUTTON : !presses) {
                continue;
            }
            var commands = switch (slot) {
                case TURN -> baseLayer.effectiveDial(serial, profile, index);
                case PRESS -> baseLayer.effectiveButton(serial, profile, index);
                case DOUBLE_PRESS -> baseLayer.effectiveDblButton(serial, profile, index);
                case HOLD -> baseLayer.effectiveHoldButton(serial, profile, index);
                case RELEASE -> baseLayer.effectiveReleaseButton(serial, profile, index);
            };
            if (!Commands.hasCommands(commands)) {
                continue;
            }
            // the control's own name says what its first slot is for; the others only go by a name of their own
            var typed = first == null ? OverlaySlot.name(setting, slot) : OverlaySlot.ownName(setting, slot);
            if (first == null) {
                first = slot;
                shown = commands;
            }
            lines.add(new Line(how(slot, kind), text(typed, commands, serial, index, slot)));
        }
        var icon = shown == null ? null : icons.getImageFrom(shown, OverlaySlot.icon(setting, first));
        var level = kind == Kind.BUTTON || device.sendsSteps(index) || !device.hasKnobRotation(index) ? -1 : Math.clamp(device.getKnobRotation(index) / 255f, 0, 1);
        var state = lines.isEmpty() ? null : reasons.of(device, index, StreamEx.of(lines).anyMatch(line -> line.text().startsWith("Mute ")));
        var color = state != null && state.color() != null ? state.color() : kind == Kind.BUTTON ? null : overlay.lightColor(serial, index);
        List<String> segments = List.of();
        if (kind != Kind.BUTTON && (state == null || state.color() == null) && device.deviceType() == DeviceType.PCPANEL_PRO) {
            var ordinal = Overlay.analogOrdinal(device, index, kind == Kind.SLIDER ? AnalogKind.SLIDER : AnalogKind.KNOB);
            var colors = proColors.resolve(device);
            if (kind == Kind.SLIDER) {
                segments = colors.sliderColors().get(ordinal);
                color = segments.getFirst();
            } else if (color(colors.dialColors().get(ordinal)) != null) { // else one that follows the knob, which the overlay knows
                color = colors.dialColors().get(ordinal);
            }
        }
        return new Control(kind, StringUtils.defaultString(label), color, segments, level,
                icon == null || icons.isDefault(icon) ? null : icon, List.copyOf(lines), state, position);
    }

    private static String how(OverlaySlot slot, Kind kind) {
        return switch (slot) {
            case TURN -> "";
            case PRESS -> kind == Kind.BUTTON ? "" : "Press";
            case DOUBLE_PRESS -> "Double";
            case HOLD -> "Hold";
            case RELEASE -> "Release";
        };
    }

    /** A long list of apps by its first two. */
    static String shortened(String title) {
        var parts = title.split(", ");
        return parts.length < 4 ? title : parts[0] + ", " + parts[1] + " +" + (parts.length - 2);
    }

    private String text(@Nullable String typed, Commands commands, String serial, int control, OverlaySlot slot) {
        var title = shortened(ActionTitle.of(commands, serial, control));
        if (StringUtils.isBlank(typed)) {
            return title;
        }
        var name = StringUtils.strip(typed);
        if (TemplateService.hasTags(name)) {
            var scope = new TemplateScope(serial, control, slot != OverlaySlot.TURN, commands, null, null, () -> title);
            name = Objects.requireNonNullElse(templates.render(name, scope, () -> title), title);
        }
        return StringUtils.defaultIfBlank(StringUtils.normalizeSpace(name), title);
    }
}
