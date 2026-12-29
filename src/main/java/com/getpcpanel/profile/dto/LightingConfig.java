package com.getpcpanel.profile.dto;

import java.util.Arrays;

import javax.annotation.Nullable;

import com.fasterxml.jackson.annotation.JsonAutoDetect;
import com.fasterxml.jackson.annotation.JsonAutoDetect.Visibility;
import com.getpcpanel.device.provider.pcpanel.DeviceType;
import com.getpcpanel.device.descriptor.DeviceDescriptor;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.Setter;

@AllArgsConstructor
@Builder(toBuilder = true)
@JsonAutoDetect(fieldVisibility = Visibility.ANY)
public class LightingConfig {
    /**
     * The wording a per-control {@code muteOverrideDeviceOrFollow} carries in save files written before
     * the property became "blank means follow this control". It means exactly what a blank value means,
     * so it resolves the same and is rewritten to blank when such a save is loaded.
     */
    public static final String LEGACY_FOLLOW_TARGET = "Follow what is controlled by this knob/slider";

    private LightingMode lightingMode;
    private String[] individualColors = {};
    private boolean[] volumeBrightnessTrackingEnabled = {};
    private String allColor;
    private byte rainbowPhaseShift;
    private byte rainbowBrightness;
    private byte rainbowSpeed;
    @Setter private byte rainbowReverse;
    @Setter private byte rainbowVertical;
    @Setter private byte waveHue;
    @Setter private byte waveBrightness;
    @Setter private byte waveSpeed;
    @Setter private byte waveReverse;
    @Setter private byte waveBounce;
    @Setter private byte breathHue;
    @Setter private byte breathBrightness;
    @Setter private byte breathSpeed;
    private SingleKnobLightingConfig[] knobConfigs = {};
    private SingleSliderLabelLightingConfig[] sliderLabelConfigs = {};
    private SingleSliderLightingConfig[] sliderConfigs = {};
    private SingleLogoLightingConfig logoConfig;
    @Getter @Setter private int globalBrightness = 100;
    /**
     * The response curve (an id from the curve library) audio-level lights brighten along: one for the device, so a
     * curve that spreads the loud end shows changes there. Blank is linear on the meter's dB scale.
     */
    @Getter @Setter @Nullable private String audioLevelCurve;
    /** The music visualizer on this profile's lights; null is off. */
    @Getter @Setter @Nullable private VisualizerConfig visualizer;

    public LightingConfig deepCopy() {
        return toBuilder()
                .knobConfigs(knobConfigs == null ? null : Arrays.copyOf(knobConfigs, knobConfigs.length))
                .sliderLabelConfigs(sliderLabelConfigs == null ? null : Arrays.copyOf(sliderLabelConfigs, sliderLabelConfigs.length))
                .sliderConfigs(sliderConfigs == null ? null : Arrays.copyOf(sliderConfigs, sliderConfigs.length))
                .visualizer(visualizer == null ? null : visualizer.copy())
                .build();
    }

    public enum LightingMode {
        ALL_COLOR, ALL_RAINBOW, ALL_WAVE, ALL_BREATH, SINGLE_COLOR, CUSTOM
    }

    private LightingConfig() {
    }

    public LightingConfig(int numKnobs, int numSliders) {
        knobConfigs = new SingleKnobLightingConfig[numKnobs];
        for (var i = 0; i < knobConfigs.length; i++) {
            knobConfigs[i] = new SingleKnobLightingConfig();
        }
        sliderLabelConfigs = new SingleSliderLabelLightingConfig[numSliders];
        for (var i = 0; i < sliderLabelConfigs.length; i++) {
            sliderLabelConfigs[i] = new SingleSliderLabelLightingConfig();
        }
        sliderConfigs = new SingleSliderLightingConfig[numSliders];
        for (var i = 0; i < sliderConfigs.length; i++) {
            sliderConfigs[i] = new SingleSliderLightingConfig();
        }
        logoConfig = new SingleLogoLightingConfig();
    }

    @SuppressWarnings("MagicNumber")
    public static LightingConfig defaultLightingConfig(DeviceType dt) {
        if (dt == DeviceType.PCPANEL_RGB) {
            var lc = new LightingConfig();
            lc.lightingMode = LightingMode.ALL_COLOR;
            lc.allColor = "#0065FF";
            return lc;
        }
        if (dt == DeviceType.PCPANEL_MINI)
            return createRainbowAnimation((byte) -128, (byte) -1, (byte) -106, false, false);
        if (dt == DeviceType.PCPANEL_PRO) {
            var lc = new LightingConfig(5, 4);
            lc.lightingMode = LightingMode.ALL_RAINBOW;
            lc.setRainbowPhaseShift((byte) 125);
            lc.setRainbowSpeed((byte) -96);
            lc.setRainbowBrightness((byte) -1);
            return lc;
        }
        throw new IllegalArgumentException("unknown deviceType");
    }

    /**
     * Default lighting for a device described by {@code descriptor}, decoupled from {@link DeviceType}.
     * For the PCPanel provider the {@code deviceKindId} is a {@link DeviceType} name, so the existing
     * per-model defaults are reused verbatim. Devices without global lighting (or an unknown kind)
     * get a benign solid-color default rather than throwing.
     */
    public static LightingConfig defaultLightingConfig(DeviceDescriptor descriptor) {
        if (descriptor.globalLighting() == null) {
            return createAllColor("#0065FF");
        }
        try {
            return defaultLightingConfig(DeviceType.valueOf(descriptor.deviceKindId()));
        } catch (IllegalArgumentException e) {
            return createAllColor("#0065FF");
        }
    }

    public static LightingConfig createRainbowAnimation(byte phaseShift, byte brightness, byte speed, boolean reverse) {
        var lc = new LightingConfig();
        lc.lightingMode = LightingMode.ALL_RAINBOW;
        lc.rainbowPhaseShift = phaseShift;
        lc.rainbowBrightness = brightness;
        lc.rainbowSpeed = speed;
        lc.rainbowReverse = (byte) (reverse ? 1 : 0);
        return lc;
    }

    public static LightingConfig createRainbowAnimation(byte phaseShift, byte brightness, byte speed, boolean reverse, boolean vertical) {
        var lc = new LightingConfig();
        lc.lightingMode = LightingMode.ALL_RAINBOW;
        lc.rainbowPhaseShift = phaseShift;
        lc.rainbowBrightness = brightness;
        lc.rainbowSpeed = speed;
        lc.rainbowReverse = (byte) (reverse ? 1 : 0);
        lc.rainbowVertical = (byte) (vertical ? 1 : 0);
        return lc;
    }

    public static LightingConfig createWaveAnimation(byte hue, byte brightness, byte speed, boolean reverse, boolean bounce) {
        var lc = new LightingConfig();
        lc.lightingMode = LightingMode.ALL_WAVE;
        lc.waveHue = hue;
        lc.waveBrightness = brightness;
        lc.waveSpeed = speed;
        lc.waveReverse = (byte) (reverse ? 1 : 0);
        lc.waveBounce = (byte) (bounce ? 1 : 0);
        return lc;
    }

    public static LightingConfig createBreathAnimation(byte hue, byte brightness, byte speed) {
        var lc = new LightingConfig();
        lc.lightingMode = LightingMode.ALL_BREATH;
        lc.breathHue = hue;
        lc.breathBrightness = brightness;
        lc.breathSpeed = speed;
        return lc;
    }

    public static LightingConfig createAllColor(String color) {
        var lc = new LightingConfig();
        lc.lightingMode = LightingMode.ALL_COLOR;
        lc.allColor = color;
        return lc;
    }

    public LightingMode lightingMode() {
        return lightingMode;
    }

    public void setLightingMode(LightingMode lightingMode) {
        this.lightingMode = lightingMode;
    }

    public String[] individualColors() {
        return individualColors;
    }

    public String allColor() {
        return allColor;
    }

    public boolean[] volumeBrightnessTrackingEnabled() {
        if (volumeBrightnessTrackingEnabled == null)
            volumeBrightnessTrackingEnabled = new boolean[0];
        return volumeBrightnessTrackingEnabled;
    }

    public byte rainbowPhaseShift() {
        return rainbowPhaseShift;
    }

    public byte rainbowBrightness() {
        return rainbowBrightness;
    }

    public byte rainbowSpeed() {
        return rainbowSpeed;
    }

    public byte rainbowReverse() {
        return rainbowReverse;
    }

    public byte rainbowVertical() {
        return rainbowVertical;
    }

    public void setRainbowPhaseShift(byte rainbowPhaseShift) {
        this.rainbowPhaseShift = rainbowPhaseShift;
    }

    public void setRainbowBrightness(byte rainbowBrightness) {
        this.rainbowBrightness = rainbowBrightness;
    }

    public void setRainbowSpeed(byte rainbowSpeed) {
        this.rainbowSpeed = rainbowSpeed;
    }

    public byte waveHue() {
        return waveHue;
    }

    public byte waveBrightness() {
        return waveBrightness;
    }

    public byte waveSpeed() {
        return waveSpeed;
    }

    public byte waveReverse() {
        return waveReverse;
    }

    public byte waveBounce() {
        return waveBounce;
    }

    public byte breathHue() {
        return breathHue;
    }

    public byte breathBrightness() {
        return breathBrightness;
    }

    public byte breathSpeed() {
        return breathSpeed;
    }

    public SingleKnobLightingConfig[] knobConfigs() {
        return knobConfigs;
    }

    public SingleSliderLabelLightingConfig[] sliderLabelConfigs() {
        return sliderLabelConfigs;
    }

    public SingleSliderLightingConfig[] sliderConfigs() {
        return sliderConfigs;
    }

    public SingleLogoLightingConfig logoConfig() {
        if (logoConfig == null) {
            logoConfig = new SingleLogoLightingConfig();
        }
        return logoConfig;
    }
}
