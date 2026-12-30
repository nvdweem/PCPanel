package com.getpcpanel.profile.setup.dto;

import java.util.List;

import com.getpcpanel.commands.Commands;

/**
 * The actions to paste. {@code runs} lists what they run on this PC when they were not copied here, to confirm first;
 * {@code incomplete} says that passwords were left out of them.
 */
public record PastedActions(Commands actions, List<String> runs, boolean incomplete) {
}
