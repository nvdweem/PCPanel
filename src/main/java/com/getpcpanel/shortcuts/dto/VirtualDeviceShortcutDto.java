package com.getpcpanel.shortcuts.dto;

import com.getpcpanel.integration.device.command.CommandShowVirtualDevice;

import jakarta.annotation.Nullable;

/**
 * The global shortcut that shows a virtual device on the screen.
 *
 * @param id        of the shortcut, by which its state is known; null when the device has none
 * @param keys      its keys as the key recorder writes them; null when the device has none
 * @param suggested keys to offer, which no other shortcut here has
 * @param show      how it shows the device, or would
 */
public record VirtualDeviceShortcutDto(@Nullable String id, @Nullable String keys, String suggested, CommandShowVirtualDevice show) {
}
