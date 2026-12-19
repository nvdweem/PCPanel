package com.getpcpanel.profile.setup.dto;

import io.quarkus.runtime.annotations.RegisterForReflection;

/** A link that opens a prefilled post; {@code fits} is false when the file must be attached to it by hand. */
@RegisterForReflection
public record ShareLinkDto(String url, boolean fits) {
}
