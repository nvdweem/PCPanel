package com.getpcpanel.rest.model.dto;

import javax.annotation.Nullable;

/**
 * What an action on a control that sends steps goes on from now: the value last received where it reads
 * ({@code received}), or else the value it sent last; {@code value} null when there is neither.
 */
public record StepNowDto(@Nullable Double value, boolean received) {
}
