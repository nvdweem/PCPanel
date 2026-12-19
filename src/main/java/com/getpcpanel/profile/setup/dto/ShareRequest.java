package com.getpcpanel.profile.setup.dto;

import javax.annotation.Nullable;

import io.quarkus.runtime.annotations.RegisterForReflection;

/** What to share: a title, a line about it, and the exported file. */
@RegisterForReflection
public record ShareRequest(String title, @Nullable String description, String json) {
}
