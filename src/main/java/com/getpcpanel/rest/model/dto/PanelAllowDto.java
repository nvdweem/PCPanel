package com.getpcpanel.rest.model.dto;

/** How asking Linux to let this user open a PCPanel ended. */
public record PanelAllowDto(Outcome outcome) {
    public enum Outcome {
        /** The udev rule is in place and applied. */
        allowed,
        /** The password dialog was closed. */
        canceled,
        /** There is no password dialog on this system, the password was refused, or the rule could not be written. */
        failed
    }
}
