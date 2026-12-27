package com.getpcpanel.template.rest.dto;

import javax.annotation.Nullable;

/**
 * A mistake in a template or condition, and how to put it right.
 *
 * @param kind     {@code unknown} (a name that doesn't exist), {@code syntax} (something left open or out) or {@code word}
 *                 (a value typed as plain text)
 * @param text     the part of the source it is about, from {@code start} to {@code end}
 * @param fix      what to put in its place; null when there is no likely one
 * @param fixLabel what the fix is called on a button
 */
public record TemplateProblemDto(String kind, String text, int start, int end, String message, @Nullable String fix, @Nullable String fixLabel) {
}
