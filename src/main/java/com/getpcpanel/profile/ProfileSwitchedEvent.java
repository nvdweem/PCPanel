package com.getpcpanel.profile;

/**
 * Fired when a device's current profile has been switched (via the UI or a hardware button).
 */
public record ProfileSwitchedEvent(String serial, String profileName) {
}
