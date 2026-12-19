package com.getpcpanel.profile.setup.dto;

import javax.annotation.Nullable;

import io.quarkus.runtime.annotations.RegisterForReflection;

/** A setup that ships with the app. */
@RegisterForReflection
public record StarterSetupDto(String id, String name, @Nullable String description, String target) {
}
