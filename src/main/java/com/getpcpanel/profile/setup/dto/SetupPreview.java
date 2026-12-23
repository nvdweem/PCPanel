package com.getpcpanel.profile.setup.dto;

import java.util.List;

import javax.annotation.Nullable;

import io.quarkus.runtime.annotations.RegisterForReflection;

/**
 * What importing a setup would do: how many controls get actions, the controls (or actions naming one) this device
 * lacks, the actions that run things on this PC, which need a confirm, and how many notifications it adds.
 */
@RegisterForReflection
public record SetupPreview(String name, @Nullable String author, @Nullable String description, int controls, List<String> skipped, List<String> runs,
                           int notifications) {
}
