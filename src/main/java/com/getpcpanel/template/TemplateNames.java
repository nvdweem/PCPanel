package com.getpcpanel.template;

import java.util.List;
import java.util.Map;

import org.apache.commons.lang3.StringUtils;

/** What the values of a template are called for people: {@code audio.defaultOutput.muted} is "Default output muted". */
final class TemplateNames {
    static final String CORE = "core";
    private static final Map<String, String> GROUPS = Map.ofEntries(Map.entry("audio", "Audio"), Map.entry("obs", "OBS"), Map.entry("wl", "Wave Link"),
            Map.entry("vm", "Voicemeeter"), Map.entry("discord", "Discord"), Map.entry("ha", "Home Assistant"), Map.entry("sonar", "SteelSeries Sonar"),
            Map.entry("streamDeck", "Stream Deck"), Map.entry("mqtt", "MQTT"), Map.entry("media", "Media"), Map.entry("bank", "Bank"), Map.entry("time", "Time"),
            Map.entry("panel", "Controls"), Map.entry("sensor", "Sensors"), Map.entry("apps", "Apps"), Map.entry("notification", "Notification"));
    /** The core variables: what each is about, and which part of it. */
    private static final Map<String, List<String>> CORE_NAMES = Map.of("value", List.of("Value", ""), "percent", List.of("This control", "level"),
            "raw", List.of("This control", "position"), "name", List.of("This control", "name"), "muted", List.of("This control", "muted"),
            "device", List.of("Device", ""), "profile", List.of("Profile", ""), "control", List.of("This control", ""), "focusApp", List.of("Focused app", ""));
    private static final Map<String, String> WORDS = Map.of("defaultInput", "default microphone", "percent", "level", "target", "this control",
            "focusApp", "focused app", "selfMuted", "you are muted", "deafened", "you are deafened");

    private TemplateNames() {
    }

    static String group(String namespace) {
        return GROUPS.getOrDefault(namespace, StringUtils.capitalize(namespace));
    }

    static String coreTitle(String name) {
        return CORE_NAMES.getOrDefault(name, List.of(StringUtils.capitalize(words(name)), "")).getFirst();
    }

    static String coreProperty(String name) {
        return CORE_NAMES.getOrDefault(name, List.of("", "")).getLast();
    }

    /** {@code recordingPaused} as "recording paused". */
    static String words(String property) {
        var known = WORDS.get(property);
        return known != null ? known : property.replaceAll("(?<=[a-z0-9])(?=[A-Z])", " ").toLowerCase(java.util.Locale.ROOT);
    }
}
