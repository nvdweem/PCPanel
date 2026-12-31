package com.getpcpanel.shortcuts.dto;

import com.getpcpanel.integration.device.command.CommandShowVirtualDevice;

import jakarta.annotation.Nullable;

/**
 * @param keys the keys the shortcut gets; null or blank removes it
 * @param show how it shows the device, whichever device it names; null leaves that as it is
 */
public record VirtualDeviceShortcutUpdateDto(@Nullable String keys, @Nullable CommandShowVirtualDevice show) {
}
