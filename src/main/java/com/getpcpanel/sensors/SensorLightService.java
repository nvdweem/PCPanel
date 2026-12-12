package com.getpcpanel.sensors;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

import javax.annotation.Nullable;

import org.apache.commons.lang3.StringUtils;

import com.getpcpanel.device.Device;
import com.getpcpanel.device.DeviceHolder;
import com.getpcpanel.integration.volume.level.AudioLevelLightService;
import com.getpcpanel.profile.BaseLayerService;
import com.getpcpanel.profile.dto.LightingConfig;
import com.getpcpanel.profile.dto.LightingConfig.LightingMode;
import com.getpcpanel.profile.dto.SensorLightConfig;
import com.getpcpanel.profile.dto.SingleKnobLightingConfig;
import com.getpcpanel.profile.dto.SingleKnobLightingConfig.SINGLE_KNOB_MODE;
import com.getpcpanel.profile.dto.SingleLogoLightingConfig;
import com.getpcpanel.profile.dto.SingleSliderLabelLightingConfig;
import com.getpcpanel.profile.dto.SingleSliderLabelLightingConfig.SINGLE_SLIDER_LABEL_MODE;
import com.getpcpanel.profile.dto.SingleLogoLightingConfig.SINGLE_LOGO_MODE;
import com.getpcpanel.profile.dto.SingleSliderLightingConfig;
import com.getpcpanel.profile.dto.SingleSliderLightingConfig.SINGLE_SLIDER_MODE;
import com.getpcpanel.rest.EventBroadcaster.VisualColorsChangedEvent;
import com.getpcpanel.sensors.dto.Sensor;
import com.getpcpanel.util.coloroverride.ColorOverrideHolder;
import com.getpcpanel.util.coloroverride.IOverrideColorProvider;
import com.getpcpanel.util.coloroverride.IOverrideColorProviderProvider;

import io.quarkus.runtime.Startup;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import jakarta.annotation.Priority;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Event;
import jakarta.inject.Inject;
import lombok.extern.log4j.Log4j2;

/**
 * The "Sensor" light mode: a knob, slider, slider label or logo light that shows a hardware reading (a temperature, a load) as a
 * colour, from its low colour at its minimum through its middle colour to its high colour at its maximum.
 *
 * <p>One thread reads the sensors once a second, only while a connected device shows such a light, and feeds the
 * colours in as overrides, below the mute colours. A light whose sensor has no reading gets no override, so it is off.
 */
@Log4j2
@Startup
@Priority(-210)
@ApplicationScoped
public class SensorLightService implements IOverrideColorProviderProvider {
    static final long INTERVAL_MS = 1000;
    /** Index of the logo among a device's lights (knobs and sliders count from 0). */
    private static final int LOGO = -1;

    @Inject DeviceHolder devices;
    @Inject BaseLayerService baseLayer;
    @Inject SensorService sensors;
    @Inject Event<VisualColorsChangedEvent> visualColorsChanged;

    private final ColorOverrideHolder holder = new ColorOverrideHolder();
    private volatile boolean running;
    @Nullable private Thread thread;

    @PostConstruct
    void start() {
        running = true;
        thread = new Thread(this::run, "sensor-lights");
        thread.setDaemon(true);
        thread.start();
    }

    @PreDestroy
    void stop() {
        running = false;
        if (thread != null) {
            thread.interrupt();
        }
    }

    @Override
    public IOverrideColorProvider getOverrideColorProvider() {
        return holder;
    }

    private void run() {
        while (running) {
            try {
                tick();
            } catch (Throwable t) {
                log.warn("Sensor lights failed to update", t);
            }
            try {
                Thread.sleep(INTERVAL_MS);
            } catch (InterruptedException e) {
                return;
            }
        }
    }

    private void tick() {
        Map<String, Sensor> readings = null;
        for (var device : devices.all()) {
            var lc = lighting(device);
            var wanted = lc == null ? Lights.NONE : sensorLights(device, lc);
            if (!wanted.isEmpty() && readings == null) {
                readings = sensors.current();
            }
            if (apply(device, lc, wanted, readings == null ? Map.of() : readings)) {
                relight(device, lc);
            }
        }
    }

    @Nullable
    private static LightingConfig lighting(Device device) {
        try {
            var lc = device.lightingConfig();
            return lc != null && lc.lightingMode() == LightingMode.CUSTOM ? lc : null;
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * A device's lights showing a sensor: knobs, sliders and the logo by combined analog index (the logo is
     * {@link #LOGO}), slider labels by slider.
     */
    private record Lights(Map<Integer, SensorLightConfig> controls, Map<Integer, SensorLightConfig> labels) {
        static final Lights NONE = new Lights(Map.of(), Map.of());

        boolean isEmpty() {
            return controls.isEmpty() && labels.isEmpty();
        }
    }

    private Lights sensorLights(Device device, LightingConfig lc) {
        var effective = baseLayer.effectiveLighting(device.getSerialNumber(), lc);
        var result = new HashMap<Integer, SensorLightConfig>();
        var labels = new HashMap<Integer, SensorLightConfig>();
        var knobs = effective.knobConfigs();
        for (var i = 0; i < knobs.length; i++) {
            var k = knobs[i];
            if (k != null && k.getMode() == SINGLE_KNOB_MODE.SENSOR && k.getSensor() != null) {
                result.put(i, k.getSensor());
            }
        }
        var sliders = effective.sliderConfigs();
        for (var j = 0; j < sliders.length; j++) {
            var sl = sliders[j];
            if (sl != null && sl.getMode() == SINGLE_SLIDER_MODE.SENSOR && sl.getSensor() != null) {
                result.put(knobs.length + j, sl.getSensor());
            }
        }
        var sliderLabels = effective.sliderLabelConfigs();
        for (var j = 0; j < sliderLabels.length; j++) {
            var label = sliderLabels[j];
            if (label != null && label.getMode() == SINGLE_SLIDER_LABEL_MODE.SENSOR && label.getSensor() != null) {
                labels.put(j, label.getSensor());
            }
        }
        var logo = effective.logoConfig();
        if (logo != null && logo.getMode() == SINGLE_LOGO_MODE.SENSOR && logo.getSensor() != null) {
            result.put(LOGO, logo.getSensor());
        }
        return new Lights(result, labels);
    }

    /** Updates this device's overrides; returns whether any colour changed. */
    private boolean apply(Device device, @Nullable LightingConfig lc, Lights lights, Map<String, Sensor> readings) {
        var serial = device.getSerialNumber();
        var knobLen = lc == null ? 0 : lc.knobConfigs().length;
        var count = knobLen + (lc == null ? 0 : lc.sliderConfigs().length);
        var changed = false;
        for (var i = LOGO; i < count; i++) {
            var color = colorOf(lights.controls().get(i), readings);
            if (i == LOGO) {
                changed |= setLogo(serial, color);
            } else if (i < knobLen) {
                changed |= setDial(serial, i, color);
            } else {
                changed |= setSlider(serial, i - knobLen, color);
            }
        }
        var labelLen = lc == null ? 0 : lc.sliderLabelConfigs().length;
        for (var j = 0; j < labelLen; j++) {
            changed |= setLabel(serial, j, colorOf(lights.labels().get(j), readings));
        }
        return changed;
    }

    /** The colour a light shows now, or null when it shows no sensor or its sensor has no reading. */
    @Nullable
    private static String colorOf(@Nullable SensorLightConfig light, Map<String, Sensor> readings) {
        var reading = light == null ? null : readings.get(StringUtils.trimToEmpty(light.getSensor()));
        return reading == null ? null : color(light, reading.value());
    }

    /** The colour a reading shows: low at min, mid halfway, high at max, blended in between and clamped outside. */
    static String color(SensorLightConfig light, double value) {
        var t = (float) position(light.getMin(), light.getMax(), value);
        return t < 0.5f
                ? AudioLevelLightService.blend(light.getLow(), light.getMid(), t * 2)
                : AudioLevelLightService.blend(light.getMid(), light.getHigh(), (t - 0.5f) * 2);
    }

    /** Where {@code value} lies from {@code min} (0) to {@code max} (1), clamped; a reversed range counts down. */
    static double position(double min, double max, double value) {
        if (max == min) {
            return value >= max ? 1 : 0;
        }
        return Math.max(0, Math.min(1, (value - min) / (max - min)));
    }

    private boolean setDial(String serial, int idx, @Nullable String color) {
        var current = holder.getDialOverride(serial, idx).map(SingleKnobLightingConfig::getColor1).orElse(null);
        if (Objects.equals(current, color)) {
            return false;
        }
        holder.setDialOverride(serial, idx, color == null ? null : new SingleKnobLightingConfig().setMode(SINGLE_KNOB_MODE.STATIC).setColor1(color));
        return true;
    }

    private boolean setLogo(String serial, @Nullable String color) {
        var current = holder.getLogoOverride(serial).map(SingleLogoLightingConfig::getColor).orElse(null);
        if (Objects.equals(current, color)) {
            return false;
        }
        holder.setLogoOverride(serial, color == null ? null : new SingleLogoLightingConfig().setMode(SINGLE_LOGO_MODE.STATIC).setColor(color));
        return true;
    }

    private boolean setSlider(String serial, int idx, @Nullable String color) {
        var current = holder.getSliderOverride(serial, idx).map(SingleSliderLightingConfig::getColor1).orElse(null);
        if (Objects.equals(current, color)) {
            return false;
        }
        holder.setSliderOverride(serial, idx, color == null ? null : new SingleSliderLightingConfig().setMode(SINGLE_SLIDER_MODE.STATIC).setColor1(color));
        return true;
    }

    private boolean setLabel(String serial, int idx, @Nullable String color) {
        var current = holder.getSliderLabelOverride(serial, idx).map(SingleSliderLabelLightingConfig::getColor).orElse(null);
        if (Objects.equals(current, color)) {
            return false;
        }
        holder.setSliderLabelOverride(serial, idx, color == null ? null : new SingleSliderLabelLightingConfig().setMode(SINGLE_SLIDER_LABEL_MODE.STATIC).setColor(color));
        return true;
    }

    private void relight(Device device, @Nullable LightingConfig lc) {
        try {
            device.setLighting(lc != null ? lc : device.lightingConfig(), true);
        } catch (Exception e) {
            log.debug("Unable to re-send sensor lighting for {}", device.getSerialNumber(), e);
            return;
        }
        visualColorsChanged.fire(new VisualColorsChangedEvent(device.getSerialNumber()));
    }
}
