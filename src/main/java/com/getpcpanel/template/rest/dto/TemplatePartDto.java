package com.getpcpanel.template.rest.dto;

import javax.annotation.Nullable;

/** A value a condition goes by: how it is written, what it is called, and what it is now. */
public record TemplatePartDto(String expression, String label, @Nullable String value) {
}
