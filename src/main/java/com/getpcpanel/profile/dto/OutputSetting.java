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
 * default. {@code condition} is a template for a light that renders to true (on), blink, or anything else (off); blank
 * lights it from its button's action. {@code level} says what a motor fader or LED ring shows: its actions' level (blank),
 * nothing, or {@code levelValue}, a template rendering a number from 0 to 100.
 */
@Data
@NoArgsConstructor
@JsonInclude(JsonInclude.Include.NON_NULL)
public class OutputSetting {
    @Nullable private String text;
    @Nullable private String condition;
    @Nullable private LevelSource level;
    @Nullable private String levelValue;

    public OutputSetting(@Nullable String text, @Nullable String condition) {
        this.text = text;
        this.condition = condition;
    }

    /** What a level output (a motor fader, an LED ring) shows. */
    public enum LevelSource {
        /** The level of the control's dial actions. */
        @JsonEnumDefaultValue actions,
        /** Nothing: a fader stays where it is put, a ring is dark. */
        none,
        /** The number {@code levelValue} renders to, 0–100. */
        value
    }

    /** Whether nothing differs from the defaults. */
    @JsonIgnore
    public boolean isEmpty() {
        return StringUtils.isBlank(text) && StringUtils.isBlank(condition) && (level == null || level == LevelSource.actions);
    }
}
