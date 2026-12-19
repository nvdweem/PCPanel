package com.getpcpanel.profile.setup.dto;

import java.util.List;

import io.quarkus.runtime.annotations.RegisterForReflection;

/**
 * An exported setup: its JSON, what the person sharing it should look over first (programs it runs, requests it sends,
 * what was left out), and the Discord members and channels it names when they were kept.
 */
@RegisterForReflection
public record SetupExport(String json, List<String> review, List<String> discordNames) {
}
