package com.getpcpanel.profile.setup.dto;

import com.getpcpanel.commands.Commands;

/** Actions copied from a slot of a control of device {@code serial}. */
public record CopyActionsRequest(String serial, Commands actions) {
}
