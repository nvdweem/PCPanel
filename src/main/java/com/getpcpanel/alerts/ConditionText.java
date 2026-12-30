package com.getpcpanel.alerts;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

import javax.annotation.Nullable;

import org.apache.commons.lang3.StringUtils;

import com.getpcpanel.profile.dto.NotificationAlert.AlertEffect;

/**
 * How a condition is written. A condition is one expression ({@code obs.streaming && muted}), saved without the
 * {@code {{ }}} of a text; one that is a whole template (a loop, say) is kept as it is. A light's older field held a
 * template that gives on, blink or off, which {@link #split} takes apart into conditions with what each shows.
 */
public final class ConditionText {
    private static final Pattern TAG = Pattern.compile("\\{\\{(.*?)}}", Pattern.DOTALL);
    private static final Pattern OPERATOR = Pattern.compile("&&|\\|\\||[!=<>]=?|\\b(?:and|eq|ne|gt|ge|lt|le|is)\\b");
    private static final Set<String> YES = Set.of("true", "on", "yes", "1");
    /** The values that are either true or false, by the last part of their name. */
    private static final Set<String> YES_OR_NO = Set.of("muted", "on", "connected", "deafened", "active", "streaming", "recording", "paused", "playing",
            "stopped", "isMuted", "talking", "selected", "virtualCam", "replayBuffer", "held", "moved", "running", "soloed", "mono");

    /** What a light does otherwise, besides on, off and blink: it is on while its button is held. */
    public static final String PRESSED = "pressed";

    private ConditionText() {
    }

    /** The template that gives {@code expression}'s value. */
    public static String template(String expression) {
        return expression.contains("{{") ? expression : "{{ " + expression.strip() + " }}";
    }

    /** {@code written} without the {@code {{ }}} around it when it is a single tag, else as it is. */
    public static String withoutSigns(String written) {
        var m = TAG.matcher(written.strip());
        return m.matches() && !m.group(1).contains("{{") && !m.group(1).strip().startsWith("#") ? m.group(1).strip() : written;
    }

    /** What a rendered condition says: steady for yes, blink, or null for no. */
    @Nullable
    public static AlertEffect verdict(@Nullable String rendered) {
        var value = StringUtils.trimToEmpty(rendered).toLowerCase(Locale.ROOT);
        return YES.contains(value) ? AlertEffect.STEADY : "blink".equals(value) ? AlertEffect.BLINK : null;
    }

    /** A condition and what the light does while it is so. */
    public record Branch(String condition, AlertEffect effect) {
    }

    /** A light's template as conditions in order, and what it does otherwise: on, blink, pressed, or null for off. */
    public record Split(List<Branch> branches, @Nullable String otherwise) {
    }

    /** Takes a light's template apart; what can't be said as conditions stays one condition holding the whole template. */
    public static Split split(String template) {
        var text = template.strip();
        if (PRESSED.equals(text)) {
            return new Split(List.of(), PRESSED);
        }
        if (!text.contains("{{")) {
            var fixed = verdict(text);
            return new Split(List.of(), fixed == null ? "off" : fixed == AlertEffect.BLINK ? "blink" : "on");
        }
        var bare = withoutSigns(text);
        if (!bare.equals(text)) {
            return new Split(List.of(new Branch(bare, AlertEffect.STEADY)), null);
        }
        var sections = sections(text);
        return sections == null ? new Split(List.of(new Branch(text, AlertEffect.STEADY)), null) : sections;
    }

    /** {@code {{#if a}}x{{#else if b}}y{{#else}}z{{/if}}} with fixed words as conditions; null when it is anything else. */
    @Nullable
    private static Split sections(String text) {
        var branches = new ArrayList<Branch>();
        String otherwise = null;
        String condition = null;
        var inElse = false;
        var m = TAG.matcher(text);
        var last = 0;
        while (m.find()) {
            var before = text.substring(last, m.start()).strip();
            var tag = m.group(1).strip().replaceFirst("^([#/])\\s+", "$1");
            var opens = tag.startsWith("#if ");
            if (opens ? last != 0 || !before.isEmpty() : condition == null && !inElse) {
                return null;
            }
            if (inElse) {
                otherwise = word(before);
            } else if (!opens) {
                branches.add(new Branch(asCondition(condition), effect(before)));
            }
            last = m.end();
            if (opens) {
                condition = tag.substring(4).strip();
            } else if (inElse || "/if".equals(tag)) {
                return "/if".equals(tag) && text.substring(last).isBlank() ? new Split(branches, "off".equals(otherwise) ? null : otherwise) : null;
            } else if (tag.startsWith("#else if ")) {
                condition = tag.substring(9).strip();
            } else if ("#else".equals(tag)) {
                inElse = true;
            } else {
                return null;
            }
        }
        return null;
    }

    private static AlertEffect effect(String word) {
        var verdict = verdict(word);
        return verdict == null ? AlertEffect.OFF : verdict;
    }

    private static String word(String word) {
        return switch (effect(word)) {
            case BLINK -> "blink";
            case STEADY -> "on";
            default -> "off";
        };
    }

    /** An {@code #if} counts any value as yes, a condition only yes itself: a value that is neither gets both answers written. */
    private static String asCondition(String expression) {
        var name = StringUtils.substringAfterLast("." + expression.replaceFirst("^!\\s*", ""), ".");
        return OPERATOR.matcher(expression.replaceAll("'[^']*'", "")).find() || YES_OR_NO.contains(name) ? expression : expression + " ? true : false";
    }
}
