package com.getpcpanel.integration.volume.choose;

import java.util.List;

import javax.annotation.Nullable;

import com.getpcpanel.commands.command.Command;

/**
 * An integration whose levels the choose-app picker offers besides the apps, when the action's
 * <em>Include other integrations</em> is on. Each integration lists its own; one that is not connected lists none.
 */
public interface ChooseTargetSource {
    /** The targets to offer now, in the order to show them. */
    List<ChooseTarget> targets();

    /**
     * The level this integration sets for {@code app} in place of the app's own volume, which then changes nothing
     * that is heard; null when it sets none.
     */
    default @Nullable ChooseTarget levelOf(String app) {
        return null;
    }

    /**
     * Whether {@code command} is one of this integration's level actions, which choosing in replace mode swaps out
     * like an App volume action, whether or not its target is listed right now.
     */
    boolean owns(Command command);
}
