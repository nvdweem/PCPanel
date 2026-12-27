package com.getpcpanel.template.rest.dto;

import javax.annotation.Nullable;

import io.quarkus.runtime.annotations.RegisterForReflection;

/**
 * A value found by searching.
 *
 * @param group    the namespace it is in, or {@code core}
 * @param title    what it is about, such as the name of a lamp
 * @param property which part of that, such as "level"; empty when it is the thing itself
 * @param insert   its whole path, without {@code {{ }}}
 */
@RegisterForReflection(targets = { TemplateMatchDto.class, TemplateMatchDto[].class })
public record TemplateMatchDto(String group, String title, String property, String insert, String kind, @Nullable String description, @Nullable String value) {
}
