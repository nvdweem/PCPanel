package com.getpcpanel.profile.dto;

import javax.annotation.Nullable;

import org.apache.commons.lang3.StringUtils;

import com.fasterxml.jackson.annotation.JsonEnumDefaultValue;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonInclude;

import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * What one output of a control shows, per profile. {@code text} is a {@code {{ … }}} template for a display; blank shows the
 * default. {@code condition} is a template for a light that renders to true (on), blink, {@code pressed} (on while its button is held), or anything else (off); blank
 * lights it from its button's action. {@code level} says what a motor fader or LED ring shows: its actions' level (blank),
 * nothing, or {@code levelValue}, a template rendering a number from 0 to 100. With {@code zeroWhenMuted} a motor fader that
 * shows its actions' level stands at 0 while what they control is muted. A meter shows how loud {@code audioSource}
 * plays (an audio-device name, {@code app:<exe>}, or blank for what the control it follows drives), or with {@code level}
 * {@link LevelSource#value} the number {@code levelValue} renders to. A button of a virtual device has {@code icon} on it, else
 * {@code text}, else what its template gives it.
 */
@Data
@NoArgsConstructor
@JsonInclude(JsonInclude.Include.NON_NULL)
public class OutputSetting {
    @Nullable private String text;
    @Nullable private String condition;
    @Nullable private LevelSource level;
    @Nullable private String levelValue;
    @Nullable private String audioSource;
    @Nullable private Boolean zeroWhenMuted;
    @Nullable private String icon;

    public OutputSetting(@Nullable String text, @Nullable String condition) {
        this.text = text;
        this.condition = condition;
    }

    /** What a level output (a motor fader, an LED ring) shows; a meter uses only {@link #value}. */
    public enum LevelSource {
        /** The level of the control's dial actions. */
        @JsonEnumDefaultValue actions,
        /** Nothing: a fader stays where it is put, a ring is dark. */
        none,
        /** The number {@code levelValue} renders to, 0–100. */
        value
    }

    /** Whether a meter shows {@link #levelValue} rather than how loud its source plays. */
    @JsonIgnore
    public boolean isMeterValue() {
        return level == LevelSource.value;
    }

    /** Whether a motor fader goes to 0 while what its actions control is muted. */
    @JsonIgnore
    public boolean isAtZeroWhenMuted() {
        return Boolean.TRUE.equals(zeroWhenMuted);
    }

    /** Whether nothing differs from the defaults. */
    @JsonIgnore
    public boolean isEmpty() {
        return StringUtils.isBlank(text) && StringUtils.isBlank(condition) && (level == null || level == LevelSource.actions)
                && StringUtils.isBlank(audioSource) && !isAtZeroWhenMuted() && StringUtils.isBlank(icon);
    }
}
