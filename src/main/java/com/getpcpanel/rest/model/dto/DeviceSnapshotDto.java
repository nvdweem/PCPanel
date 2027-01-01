package com.getpcpanel.rest.model.dto;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.IntStream;

import javax.annotation.Nullable;

import com.fasterxml.jackson.annotation.JsonTypeName;
import com.getpcpanel.device.Device;
import com.getpcpanel.device.descriptor.AnalogInputSpec;
import com.getpcpanel.device.descriptor.DeviceDescriptor;
import com.getpcpanel.device.descriptor.LightGroupKind;
import com.getpcpanel.device.feedback.ControlFace;
import com.getpcpanel.device.feedback.OutputLevelsChangedEvent;
import com.getpcpanel.device.feedback.ShownText;
import com.getpcpanel.device.provider.midi.template.MidiTemplate.TemplateControl;
import com.getpcpanel.integration.device.dto.BrightnessOwner;
import com.getpcpanel.profile.DeviceSave;
import com.getpcpanel.profile.Profile;
import com.getpcpanel.profile.dto.LightingConfig;
import com.getpcpanel.profile.dto.NotificationAlert;
import com.getpcpanel.profile.dto.NotificationShow;
import com.getpcpanel.device.provider.pcpanel.ProVisualColorsService;
import com.getpcpanel.rest.model.ws.WsEvent;

import one.util.streamex.StreamEx;

/**
 * Full device state snapshot sent over WebSocket on connection.
 * Combines DeviceDto fields with lighting config, the active profile's
 * assignments, and the current analog knob values — so the frontend
 * never needs separate HTTP calls just to display device state.
 */
@JsonTypeName("device_snapshot")
public record DeviceSnapshotDto(
        // ── core device fields (same as DeviceDto) ──────────────────────────
        String serial,
        String displayName,
        String deviceType,
        int analogCount,
        int buttonCount,
        boolean hasLogoLed,
        DeviceDescriptor descriptor,
        String currentProfile,
        List<String> profiles,
        // ── extra snapshot fields ────────────────────────────────────────────
        LightingConfig lightingConfig,
        ProfileSnapshotDto currentProfileSnapshot,
        // The device's base-layer profile assignments (null when none is flagged, or it is the active
        // profile). Lets the UI show base-layer fallbacks per slot and edit them in place.
        @Nullable ProfileSnapshotDto baseLayerSnapshot,
        // The bank the current profile runs; null without banks, and for a device that isn't connected (it starts on the first).
        @Nullable String activeBank,
        List<Integer> analogValues,
        // What each level output (an LED ring, a motor fader) was last sent, by output index, 0–255.
        Map<Integer, Integer> outputLevels,
        // Which lights the device was last told to show, by output index: on or blink (an unlit light is absent).
        Map<Integer, String> outputLights,
        // What each display shows, by output index.
        Map<Integer, ShownText> outputTexts,
        // What buttons have on them in place of what their template gives them, by output index.
        Map<Integer, ControlFace> outputFaces,
        // Which lights follow a condition or their actions' state, by output index.
        Set<Integer> outputFollowing,
        // The function a virtual device is in: normal, or the id of the button that switches to it.
        String function,
        List<String> dialColors,
        List<String> sliderLabelColors,
        List<List<String>> sliderColors,
        String logoColor,
        // What sets the brightness instead of lightingConfig.globalBrightness; null when that applies.
        @Nullable BrightnessOwner brightnessOwner,
        // False for a saved device that isn't connected: drawn and edited from its save, with no live values.
        boolean connected,
        // The notifications of each control on every profile, and how each control shows more than one, by control.
        Map<String, List<NotificationAlert>> notifications,
        Map<String, NotificationShow> notificationShow
) implements WsEvent {
    /**
     * WsEvent type discriminator understood by the frontend.
     */
    public String type() {
        return "device_snapshot";
    }

    public static DeviceSnapshotDto from(Device device, DeviceSave deviceSave, ProVisualColorsService proVisualColorsService,
            @Nullable BrightnessOwner brightnessOwner, @Nullable String activeBank, OutputLevelsChangedEvent shown,
            Set<Integer> outputFollowing, String function) {
        var dt = device.deviceType();
        var descriptor = device.descriptor();
        var profile = device.currentProfile();
        // PCPanel devices report counts/kind from the legacy enum (unchanged); descriptor-only
        // devices (Deej, generic) have no DeviceType, so derive everything from the descriptor.
        var analogCount = dt != null ? dt.getAnalogCount() : descriptor.analogInputs().size();
        var buttonCount = dt != null ? dt.getButtonCount() : descriptor.digitalInputs().size();
        var deviceTypeName = dt != null ? dt.name() : descriptor.deviceKindId();
        // Mirror DeviceDto.from: a descriptor-only device (no DeviceType) derives logo-LED presence from
        // its descriptor's light outputs, so REST and WS snapshots agree for a future lit generic device.
        var hasLogoLed = dt != null ? dt.isHasLogoLed()
                : StreamEx.of(descriptor.lightOutputs()).anyMatch(l -> l.group() == LightGroupKind.LOGO);
        var visualColors = proVisualColorsService.resolve(device);
        // The base layer fills in for controls the active profile leaves blank; surface it so the UI
        // can show those fallbacks (and edit them). Skip it when the base layer IS the active profile.
        var baseLayer = StreamEx.of(deviceSave.getProfiles()).findFirst(Profile::isBaseLayer).filter(b -> b != profile).orElse(null);

        var knobValues = knobValues(device, analogCount);

        return new DeviceSnapshotDto(
                device.getSerialNumber(),
                device.getDisplayName(),
                deviceTypeName,
                analogCount,
                buttonCount,
                hasLogoLed,
                descriptor,
                deviceSave.getCurrentProfileName(),
                StreamEx.of(deviceSave.getProfiles()).map(Profile::getName).toList(),
                device.getSavedLightingConfig(),
                ProfileSnapshotDto.from(profile),
                baseLayer == null ? null : ProfileSnapshotDto.from(baseLayer),
                activeBank,
                knobValues,
                shown.levels(),
                shown.lights(),
                shown.texts(),
                shown.faces(),
                outputFollowing,
                function,
                visualColors.dialColors(),
                visualColors.sliderLabelColors(),
                visualColors.sliderColors(),
                visualColors.logoColor(),
                brightnessOwner,
                true,
                orEmpty(deviceSave.getNotifications()),
                orEmpty(deviceSave.getNotificationShow())
        );
    }

    /**
     * A saved device that isn't connected, from its save alone: its stored descriptor, current profile and lighting, every
     * control at 0 and no lights. Null without a stored descriptor (a legacy save the device never connected to since).
     */
    @Nullable
    public static DeviceSnapshotDto offline(String serial, DeviceSave deviceSave) {
        var descriptor = deviceSave.getCapabilities();
        if (descriptor == null) {
            return null;
        }
        var profile = deviceSave.getProfile(deviceSave.getCurrentProfileName()).or(() -> deviceSave.getProfiles().stream().findFirst()).orElse(null);
        if (profile == null) {
            return null;
        }
        var dto = DeviceDto.from(serial, deviceSave, descriptor);
        var baseLayer = StreamEx.of(deviceSave.getProfiles()).findFirst(Profile::isBaseLayer).filter(b -> b != profile).orElse(null);
        var size = Math.max(dto.analogCount(), StreamEx.of(descriptor.analogInputs()).mapToInt(AnalogInputSpec::index).max().orElse(-1) + 1);
        return new DeviceSnapshotDto(
                serial,
                deviceSave.getDisplayName(),
                dto.deviceType() != null ? dto.deviceType().name() : descriptor.deviceKindId(),
                dto.analogCount(),
                dto.buttonCount(),
                dto.hasLogoLed(),
                descriptor,
                profile.getName(),
                dto.profiles(),
                profile.getLightingConfig(),
                ProfileSnapshotDto.from(profile),
                baseLayer == null ? null : ProfileSnapshotDto.from(baseLayer),
                null,
                IntStream.range(0, size).mapToObj(i -> 0).toList(),
                Map.of(),
                Map.of(),
                Map.of(),
                Map.of(),
                Set.of(),
                TemplateControl.NORMAL,
                List.of(),
                List.of(),
                List.of(),
                "#000000",
                null,
                false,
                orEmpty(deviceSave.getNotifications()),
                orEmpty(deviceSave.getNotificationShow())
        );
    }

    private static <V> Map<String, V> orEmpty(@Nullable Map<String, V> map) {
        return map == null ? Map.of() : map;
    }

    /**
     * The analog values by index, up to the highest index the device has: a template device numbers all its controls in
     * one space, so its analog inputs need not be {@code 0..count-1}.
     */
    public static List<Integer> knobValues(Device device, int analogCount) {
        var size = Math.max(analogCount, StreamEx.of(device.descriptor().analogInputs()).mapToInt(AnalogInputSpec::index).max().orElse(-1) + 1);
        return IntStream.range(0, size).mapToObj(device::getKnobRotation).toList();
    }
}
