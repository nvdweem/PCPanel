package com.getpcpanel.commands;

import java.util.Optional;
import java.util.function.Function;

import javax.annotation.Nullable;

import org.apache.commons.lang3.StringUtils;

import com.getpcpanel.commands.command.Command;
import com.getpcpanel.commands.command.DisplayText;
import com.getpcpanel.commands.meta.CommandMeta;

import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import lombok.extern.log4j.Log4j2;
import one.util.streamex.StreamEx;

/**
 * The text a control gets when nobody typed one: on a display, in the overlay and as {@code {{ name }}}. It is what the
 * first action that knows its target controls, such as an app or a channel, else the name of the first action.
 */
@Log4j2
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class ControlName {
    /** The name for the control that runs {@code commands}; null without actions. */
    @Nullable
    public static String of(@Nullable Commands commands, @Nullable String serial, int control) {
        if (!Commands.hasCommands(commands)) {
            return null;
        }
        return first(commands, c -> targetOf(c, serial, control)).or(() -> first(commands, ControlName::typeOf)).orElse("");
    }

    /** {@link #of(Commands, String, int)} for one action. */
    public static String of(Command command, @Nullable String serial, int control) {
        return StringUtils.defaultIfBlank(targetOf(command, serial, control), typeOf(command));
    }

    /** What the action is called in the list of actions. */
    public static String typeOf(Command command) {
        var meta = command.getClass().getAnnotation(CommandMeta.class);
        return meta == null ? "" : meta.label();
    }

    private static Optional<String> first(Commands commands, Function<Command, String> name) {
        return StreamEx.of(commands.getCommands()).map(name).findFirst(StringUtils::isNotBlank);
    }

    /** What the action controls; blank when that isn't known now. */
    private static String targetOf(Command command, @Nullable String serial, int control) {
        try {
            var named = serial != null && command instanceof DisplayText display ? display.displayText(serial, control) : null;
            return named == null ? StringUtils.defaultString(command.buildLabel()) : named;
        } catch (RuntimeException e) {
            log.debug("No name from {}", command.getClass().getSimpleName(), e);
            return "";
        }
    }
}
