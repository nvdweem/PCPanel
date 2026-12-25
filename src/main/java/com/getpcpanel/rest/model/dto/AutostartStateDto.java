package com.getpcpanel.rest.model.dto;

/**
 * Whether PCPanel is registered to start when the user signs in.
 *
 * @param supported    the running build can manage the registration (an installed Windows or Linux build)
 * @param enabled      some startup registration exists: on Windows the {@code HKCU\Run} value or the elevated task, on Linux an
 *                     XDG autostart entry
 * @param elevatedTask the Windows installer's "run as administrator" scheduled task exists; the registration is
 *                     then the installer's to change, and the UI shows the switch on but read-only
 */
public record AutostartStateDto(boolean supported, boolean enabled, boolean elevatedTask) {
}
