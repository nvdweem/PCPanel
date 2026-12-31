package com.getpcpanel.integration.volume.overlay;

import java.util.Map;
import java.util.regex.Pattern;

import javax.annotation.Nullable;

import org.apache.commons.lang3.StringUtils;

import com.getpcpanel.alerts.AlertService;
import com.getpcpanel.device.Device;
import com.getpcpanel.device.descriptor.AnalogKind;
import com.getpcpanel.device.feedback.FeedbackService;
import com.getpcpanel.integration.visualizer.VisualizerService;
import com.getpcpanel.integration.volume.overlay.ControlMap.State;
import com.getpcpanel.integration.volume.platform.AppRef;
import com.getpcpanel.profile.BaseLayerService;
import com.getpcpanel.profile.dto.LightingConfig;
import com.getpcpanel.profile.dto.LightingConfig.LightingMode;
import com.getpcpanel.profile.dto.NotificationAlert;
import com.getpcpanel.profile.dto.SensorLightConfig;
import com.getpcpanel.profile.dto.SingleKnobLightingConfig.SINGLE_KNOB_MODE;
import com.getpcpanel.profile.dto.SingleLogoLightingConfig.SINGLE_LOGO_MODE;
import com.getpcpanel.profile.dto.SingleSliderLightingConfig.SINGLE_SLIDER_MODE;
import com.getpcpanel.sensors.SensorLightService;
import com.getpcpanel.sensors.SensorService;
import com.getpcpanel.sensors.dto.Sensor;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import one.util.streamex.StreamEx;

/** Why a light has the color it has now, for one that shows more than a color someone chose: "CPU load 63 %", "Muted". */
@ApplicationScoped
class LightReason {
    static final int LOGO = -1;
    private static final Pattern PART = Pattern.compile("(!?)\\s*([^=!<>]+?)\\s*(?:(==|!=|>=|<=|>|<)\\s*(.+))?");
    private static final Pattern QUOTED = Pattern.compile("['\"]([^'\"]*)['\"]");
    /** How the first word of a value is written; blank for one that says nothing by itself. */
    private static final Map<String, String> SUBJECTS = Map.ofEntries(Map.entry("obs", "OBS"), Map.entry("wl", "Wave Link"), Map.entry("vm", "Voicemeeter"),
            Map.entry("discord", "Discord"), Map.entry("mqtt", "MQTT"), Map.entry("sonar", "Sonar"), Map.entry("streamDeck", "Stream Deck"), Map.entry("media", "Media"),
            Map.entry("time", "Time"), Map.entry("bank", "Bank"), Map.entry("profile", "Profile"), Map.entry("focusApp", "App in front"),
            Map.entry("ha", "Home Assistant"), Map.entry("audio", "Sound"), Map.entry("apps", "App"), Map.entry("sensor", "Sensor"), Map.entry("panel", "Control"));

    @Inject AlertService alerts;
    @Inject VisualizerService visualizer;
    @Inject BaseLayerService baseLayer;
    @Inject SensorService sensors;
    @Inject FeedbackService feedback;

    /** @param index the control, or {@link #LOGO}; {@code mutes} whether pressing it mutes something */
    @Nullable
    State of(Device device, int index, boolean mutes) {
        var serial = device.getSerialNumber();
        var drawn = device.descriptor().layout() != null;
        var alert = alerts.showing(serial, drawn ? AlertService.TEMPLATE_CONTROL + index : light(device, index)).orElse(null);
        if (alert != null && alert.isNotification()) {
            return new State(notification(alert), alert.color());
        }
        if (drawn) {
            if (alert != null) {
                return new State(condition(alert, mutes), null);
            }
            return Boolean.TRUE.equals(feedback.actionState(serial, device.currentProfile(), index)) ? new State(mutes ? "Muted" : "On", null) : null;
        }
        if (visualizer.isShowing(serial)) {
            return null; // it lights the whole device, and says so by itself
        }
        if (alert != null) {
            return new State(condition(alert, true), alert.color());
        }
        var lighting = device.lightingConfig();
        return lighting == null || lighting.lightingMode() != LightingMode.CUSTOM ? null : mode(device, baseLayer.effectiveLighting(serial, lighting), index);
    }

    @Nullable
    private State mode(Device device, LightingConfig lighting, int index) {
        var ordinal = ordinal(device, index);
        if (index == LOGO) {
            var logo = lighting.logoConfig();
            return logo == null ? null : logo.getMode() == SINGLE_LOGO_MODE.SENSOR ? sensor(logo.getSensor())
                    : logo.getMode() == SINGLE_LOGO_MODE.AUDIO_LEVEL ? new State("Audio level", logo.getColor()) : null;
        }
        if (isSlider(device, index)) {
            var slider = ordinal < lighting.sliderConfigs().length ? lighting.sliderConfigs()[ordinal] : null;
            return slider == null ? null : slider.getMode() == SINGLE_SLIDER_MODE.SENSOR ? sensor(slider.getSensor())
                    : slider.getMode() == SINGLE_SLIDER_MODE.AUDIO_LEVEL ? new State("Audio level", slider.getColor1()) : null;
        }
        var knob = ordinal < lighting.knobConfigs().length ? lighting.knobConfigs()[ordinal] : null;
        return knob == null ? null : knob.getMode() == SINGLE_KNOB_MODE.SENSOR ? sensor(knob.getSensor())
                : knob.getMode() == SINGLE_KNOB_MODE.AUDIO_LEVEL ? new State("Audio level", knob.getColor1()) : null;
    }

    @Nullable
    private State sensor(@Nullable SensorLightConfig light) {
        var reading = light == null ? null : sensors.current().get(StringUtils.trimToEmpty(light.getSensor()));
        return reading == null ? null : new State(text(reading), SensorLightService.color(light, reading.value()));
    }

    static String text(Sensor reading) {
        return (reading.name() + " " + Math.round(reading.value()) + " " + reading.unit()).strip();
    }

    private static String notification(NotificationAlert alert) {
        var app = StringUtils.isNotBlank(alert.app()) ? AppRef.shortLabel(alert.app()) : StringUtils.defaultString(alert.source());
        return switch (alert.trigger()) {
            case MIC_IN_USE -> app.isBlank() ? "Microphone in use" : app + " uses the microphone";
            case WINDOW_TITLE -> app.isBlank() ? "Window title" : app + " window";
            default -> app.isBlank() ? "Notification" : app + " notification";
        };
    }

    private String condition(NotificationAlert alert, boolean mutes) {
        return switch (alert.trigger()) {
            case MUTED -> mutes || StringUtils.isNotBlank(alert.source()) ? "Muted" : "On";
            default -> readable(StringUtils.defaultString(alert.condition()), sensors.current());
        };
    }

    /** A condition in words: {@code obs.streaming && !muted} is "OBS streaming and not muted". */
    static String readable(String condition, Map<String, Sensor> readings) {
        if (condition.isBlank() || condition.contains("{{")) {
            return "Own condition";
        }
        var words = StringUtils.capitalize(StreamEx.split(condition, "\\|\\|").map(either ->
                StreamEx.split(either, "&&").map(part -> part(part.strip(), readings)).joining(" and ")).joining(" or "));
        return words.isBlank() ? "Own condition" : words;
    }

    private static String part(String part, Map<String, Sensor> readings) {
        var m = PART.matcher(part);
        if (!m.matches()) {
            return part;
        }
        var value = m.group(2);
        var names = QUOTED.matcher(value).results().map(r -> r.group(1)).filter(n -> !n.isBlank()).toList();
        for (var name : names) {
            if (readings.get(name) != null) {
                return text(readings.get(name)); // the reading tells more than the limit it passed
            }
        }
        var path = value.replaceAll("\\([^)]*\\)", "").split("\\.");
        // an id of Windows or of an app's own says nothing to anyone
        var named = StreamEx.of(names).filter(n -> n.length() < 40 && !n.contains("{")).map(AppRef::shortLabel).joining(" ");
        var last = path[path.length - 1];
        var property = path.length == 1 || "get".equals(last) || "value".equals(last) || "name".equals(last) || "on".equals(last) || "target".equals(last) ? ""
                : StringUtils.join(StringUtils.splitByCharacterTypeCamelCase(last), " ").toLowerCase();
        var subject = !named.isBlank() ? named : "target".equals(path[Math.max(0, path.length - 2)]) ? "" : SUBJECTS.getOrDefault(path[0], path[0]);
        var said = StringUtils.normalizeSpace(subject + " " + property);
        if (m.group(3) == null) {
            return m.group(1).isEmpty() ? said + ("on".equals(last) ? " on" : "") : ("on".equals(last) ? said + " off" : "not " + said);
        }
        var to = StringUtils.strip(m.group(4), "'\" ");
        return said + switch (m.group(3)) {
            case ">", ">=" -> " above ";
            case "<", "<=" -> " below ";
            case "!=" -> " not ";
            default -> " ";
        } + to;
    }

    private static boolean isSlider(Device device, int index) {
        return device.descriptor().analogInputs().stream().anyMatch(a -> a.index() == index && a.kind() == AnalogKind.SLIDER);
    }

    private static int ordinal(Device device, int index) {
        return Overlay.analogOrdinal(device, index, isSlider(device, index) ? AnalogKind.SLIDER : AnalogKind.KNOB);
    }

    private static String light(Device device, int index) {
        return index == LOGO ? "logo" : (isSlider(device, index) ? "slider:" : "knob:") + ordinal(device, index);
    }
}
