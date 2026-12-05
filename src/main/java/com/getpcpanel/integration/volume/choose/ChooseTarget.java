package com.getpcpanel.integration.volume.choose;

import com.getpcpanel.commands.command.Command;
import com.getpcpanel.commands.command.DialAction.DialCommandParams;

/**
 * Something the choose-app picker can put on a dial: an app ({@link AppTarget}), or a level of another integration
 * (a Wave Link channel, a Voicemeeter strip, …) that a {@link ChooseTargetSource} lists while it is connected.
 */
public interface ChooseTarget {
    /** The row's name in the picker. */
    String label();

    /** The row's side text in the picker: the integration it belongs to, or "Playing" for an app with sound. */
    String detail();

    /** Whether {@code command}, one of a dial's actions, controls this target. */
    boolean controlledBy(Command command);

    /** A dial action that controls this target, with {@code params} as its range settings. */
    Command create(DialCommandParams params);
}
