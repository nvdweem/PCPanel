package com.getpcpanel.rest.model.dto;

import javax.annotation.Nullable;

/** Adds a virtual device: its name, the template it runs (a new, empty one when null), and the starter setup it begins with (no actions when null). */
public record AddVirtualDeviceDto(@Nullable String name, @Nullable String templateId, @Nullable String setupId) {
}
