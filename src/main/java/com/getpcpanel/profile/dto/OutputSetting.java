package com.getpcpanel.profile.dto;

import javax.annotation.Nullable;

import com.fasterxml.jackson.annotation.JsonInclude;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * What one output of a control shows, per profile. {@code text} is a {@code {{ … }}} template for a display; blank shows the
 * default. {@code condition} is a template for a light that renders to true (on), blink, or anything else (off); blank
 * lights it from its button's action.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@JsonInclude(JsonInclude.Include.NON_NULL)
public class OutputSetting {
    @Nullable private String text;
    @Nullable private String condition;
}
