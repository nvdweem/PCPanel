package com.getpcpanel.integration.volume.choose;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.Predicate;

import javax.annotation.Nullable;

import org.apache.commons.lang3.StringUtils;

import com.getpcpanel.commands.Commands;
import com.getpcpanel.commands.CommandsType;
import com.getpcpanel.commands.command.Command;
import com.getpcpanel.commands.command.DialAction;
import com.getpcpanel.commands.command.DialAction.DialCommandParams;
import com.getpcpanel.integration.volume.command.ChooseAppMode;
import com.getpcpanel.integration.volume.command.CommandVolumeProcess;
import com.getpcpanel.integration.volume.command.FocusAppMode;
import com.getpcpanel.integration.volume.platform.AppRef;
import com.getpcpanel.integration.volume.platform.AudioApp;

/**
 * What choosing does to a dial's actions, the same edit a user could make on the control page.
 *
 * <p>In {@link ChooseAppMode#replace} the chosen target takes the place of the dial's first <em>choosable</em> action
 * (an App volume action, or a level action of an integration the picker can list), keeping its range settings, and the
 * dial's other choosable actions go; its other actions stay. In {@link ChooseAppMode#add} an app joins the apps of the
 * dial's App volume action and an integration target gets an action of its own; either leaves the dial when it was
 * on it already.
 */
final class ChooseAppAssignment {
    private ChooseAppAssignment() {
    }

    /**
     * @param commands the dial's actions after the choice
     * @param action   the action the dial now has for the target; null when the target was taken off
     * @param changed  whether anything changed at all
     * @param removed  whether the target was taken off the dial
     */
    record Result(Commands commands, @Nullable Command action, boolean changed, boolean removed) {
    }

    /** The apps the dial's App volume actions control, in order. */
    static List<String> assigned(@Nullable Commands dial) {
        var names = new LinkedHashSet<String>();
        for (var command : Commands.cmds(dial)) {
            if (command instanceof CommandVolumeProcess process && process.getProcessName() != null) {
                names.addAll(process.getProcessName());
            }
        }
        return List.copyOf(names);
    }

    /** Whether one of the dial's actions controls {@code target}. */
    static boolean assigned(@Nullable Commands dial, ChooseTarget target) {
        return Commands.cmds(dial).stream().anyMatch(target::controlledBy);
    }

    /** Choosing app {@code app}, with only App volume actions choosable. */
    static Result apply(@Nullable Commands dial, String app, ChooseAppMode mode) {
        return apply(dial, new AppTarget(new AudioApp(app, app, false)), mode, CommandVolumeProcess.class::isInstance);
    }

    static Result apply(@Nullable Commands dial, ChooseTarget target, ChooseAppMode mode, Predicate<Command> choosable) {
        var commands = new ArrayList<>(Commands.cmds(dial));
        var type = dial == null ? null : dial.getType();
        var isChoosable = choosable.or(CommandVolumeProcess.class::isInstance);
        var first = indexOf(commands, isChoosable);
        var params = first < 0 ? DialCommandParams.DEFAULT : paramsOf(commands.get(first));
        if (mode == ChooseAppMode.add) {
            return target instanceof AppTarget app ? addApp(commands, type, app.name(), params) : toggle(commands, type, target, params);
        }
        if (first < 0) {
            var created = target.create(params);
            commands.add(created);
            return new Result(new Commands(commands, type), created, true, false);
        }
        var existing = commands.get(first);
        var others = commands.stream().skip(first + 1L).filter(isChoosable).count();
        if (others == 0 && isExactly(existing, target)) {
            return new Result(dial, existing, false, false);
        }
        var replaced = target instanceof AppTarget app && existing instanceof CommandVolumeProcess process
                ? like(List.of(app.name()), process)
                : target.create(params);
        var result = new ArrayList<Command>();
        for (var i = 0; i < commands.size(); i++) {
            if (i == first) {
                result.add(replaced);
            } else if (!isChoosable.test(commands.get(i))) {
                result.add(commands.get(i));
            }
        }
        return new Result(new Commands(result, type), replaced, true, false);
    }

    /** What putting the focused app on a dial does; {@code target} is on the dial already when one of its actions controls it. */
    static Result apply(@Nullable Commands dial, ChooseTarget target, FocusAppMode mode, Predicate<Command> choosable) {
        var there = assigned(dial, target);
        if (mode == FocusAppMode.add && there || mode == FocusAppMode.remove && !there) {
            return new Result(dial == null ? new Commands(List.of(), null) : dial, null, false, false);
        }
        return apply(dial, target, mode == FocusAppMode.replace ? ChooseAppMode.replace : ChooseAppMode.add, choosable);
    }

    /** Puts app {@code app} on the dial's first App volume action, or takes it off every one that has it. */
    private static Result addApp(List<Command> commands, @Nullable CommandsType type, String app, DialCommandParams params) {
        var first = indexOf(commands, CommandVolumeProcess.class::isInstance);
        if (first < 0) {
            var created = new CommandVolumeProcess(List.of(app), "", false, params);
            commands.add(created);
            return new Result(new Commands(commands, type), created, true, false);
        }
        if (commands.stream().anyMatch(command -> has(command, app))) {
            var left = new ArrayList<Command>();
            for (var command : commands) {
                if (!has(command, app)) {
                    left.add(command);
                    continue;
                }
                var process = (CommandVolumeProcess) command;
                var remaining = process.getProcessName().stream().filter(name -> !same(name, app)).toList();
                if (!remaining.isEmpty()) {
                    left.add(like(remaining, process));
                }
            }
            return new Result(new Commands(left, type), null, true, true);
        }
        var existing = (CommandVolumeProcess) commands.get(first);
        var names = existing.getProcessName() == null ? List.<String>of() : existing.getProcessName();
        var added = new ArrayList<>(names);
        added.add(app);
        var updated = like(added, existing);
        commands.set(first, updated);
        return new Result(new Commands(commands, type), updated, true, false);
    }

    private static boolean has(Command command, String app) {
        return command instanceof CommandVolumeProcess process && process.getProcessName() != null
                && process.getProcessName().stream().anyMatch(name -> same(name, app));
    }

    /** Gives an integration target an action of its own, or takes off every action that controls it. */
    private static Result toggle(List<Command> commands, @Nullable CommandsType type, ChooseTarget target, DialCommandParams params) {
        if (commands.removeIf(target::controlledBy)) {
            return new Result(new Commands(commands, type), null, true, true);
        }
        var created = target.create(params);
        commands.add(created);
        return new Result(new Commands(commands, type), created, true, false);
    }

    /** Whether {@code command} controls {@code target} and nothing else. */
    private static boolean isExactly(Command command, ChooseTarget target) {
        if (target instanceof AppTarget app) {
            return command instanceof CommandVolumeProcess process && process.getProcessName() != null
                    && process.getProcessName().size() == 1 && same(process.getProcessName().getFirst(), app.name());
        }
        return target.controlledBy(command);
    }

    private static int indexOf(List<Command> commands, Predicate<Command> which) {
        for (var i = 0; i < commands.size(); i++) {
            if (which.test(commands.get(i))) {
                return i;
            }
        }
        return -1;
    }

    private static DialCommandParams paramsOf(Command command) {
        var params = command instanceof DialAction dial ? dial.getDialParams() : null;
        return params == null ? DialCommandParams.DEFAULT : params;
    }

    /**
     * Whether two app names name the same target, as an App volume action matches them (case and {@code .exe} aside):
     * the same app and the same process role, or both without one.
     */
    static boolean same(@Nullable String a, @Nullable String b) {
        var x = AppRef.parse(a);
        var y = AppRef.parse(b);
        return StringUtils.equalsIgnoreCase(stripExe(x.name()), stripExe(y.name())) && Objects.equals(x.role(), y.role());
    }

    /** Whether {@code app} is one of {@code names}. */
    static boolean contains(Set<String> names, String app) {
        return names.stream().anyMatch(name -> same(name, app));
    }

    private static String stripExe(@Nullable String value) {
        return StringUtils.removeEndIgnoreCase(StringUtils.trimToEmpty(value), ".exe");
    }

    private static CommandVolumeProcess like(List<String> names, CommandVolumeProcess like) {
        return new CommandVolumeProcess(List.copyOf(names), like.getDevice(), like.isUnMuteOnVolumeChange(), like.isMuteAtZero(), like.getDialParams());
    }
}
