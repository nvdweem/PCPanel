package com.getpcpanel.profile.setup.dto;

import javax.annotation.Nullable;

import io.quarkus.runtime.annotations.RegisterForReflection;

/** Which profile to export as a setup, under what name, and whether its Discord members and channels and its notifications go along. */
@RegisterForReflection
public record SetupExportRequest(String profile, String name, @Nullable String author, @Nullable String description, boolean keepDiscord,
                                 boolean keepNotifications) {
}
