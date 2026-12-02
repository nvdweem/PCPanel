package com.getpcpanel.integration.volume.choose;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import javax.annotation.Nullable;

import org.apache.commons.lang3.StringUtils;

import com.getpcpanel.commands.Commands;
import com.getpcpanel.commands.command.Command;
import com.getpcpanel.commands.command.DialAction.DialCommandParams;
import com.getpcpanel.integration.volume.command.ChooseAppMode;
import com.getpcpanel.integration.volume.command.CommandVolumeProcess;

/**
 * What choosing an app does to a dial's actions, the same edit a user could make on the control page: in
 * {@link ChooseAppMode#replace} the dial's App volume action controls the chosen app instead (keeping its other
 * settings, and the dial's other actions), in {@link ChooseAppMode#add} the app joins the apps it controls, or leaves
 * them when it was one already. A dial without an App volume action gets one.
 */
final class ChooseAppAssignment {
    private ChooseAppAssignment() {
    }

    /**
     * @param commands the dial's actions after the choice
     * @param action   the App volume action the dial now has for the app; null when the app was taken off
     * @param changed  whether anything changed at all
     * @param removed  whether the app was taken off the dial
     */
    record Result(Commands commands, @Nullable CommandVolumeProcess action, boolean changed, boolean removed) {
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

    static Result apply(@Nullable Commands dial, String app, ChooseAppMode mode) {
        var commands = new ArrayList<>(Commands.cmds(dial));
        var type = dial == null ? null : dial.getType();
        var first = -1;
        for (var i = 0; i < commands.size(); i++) {
            if (commands.get(i) instanceof CommandVolumeProcess) {
                first = i;
                break;
            }
        }
        if (first < 0) {
            var created = create(List.of(app), null);
            commands.add(created);
            return new Result(new Commands(commands, type), created, true, false);
        }
        var existing = (CommandVolumeProcess) commands.get(first);
        var names = existing.getProcessName() == null ? List.<String>of() : existing.getProcessName();
        if (mode == ChooseAppMode.add) {
            if (names.stream().anyMatch(name -> same(name, app))) {
                var remaining = names.stream().filter(name -> !same(name, app)).toList();
                if (remaining.isEmpty()) {
                    commands.remove(first);
                } else {
                    commands.set(first, create(remaining, existing));
                }
                return new Result(new Commands(commands, type), null, true, true);
            }
            var added = new ArrayList<>(names);
            added.add(app);
            var updated = create(added, existing);
            commands.set(first, updated);
            return new Result(new Commands(commands, type), updated, true, false);
        }
        var others = commands.stream().skip(first + 1L).filter(CommandVolumeProcess.class::isInstance).count();
        if (others == 0 && names.size() == 1 && same(names.getFirst(), app)) {
            return new Result(dial, existing, false, false);
        }
        var replaced = create(List.of(app), existing);
        var result = new ArrayList<Command>();
        for (var i = 0; i < commands.size(); i++) {
            if (i == first) {
                result.add(replaced);
            } else if (!(commands.get(i) instanceof CommandVolumeProcess)) {
                result.add(commands.get(i));
            }
        }
        return new Result(new Commands(result, type), replaced, true, false);
    }

    /** Whether two app names name the same app, as an App volume action matches them (case and {@code .exe} aside). */
    static boolean same(@Nullable String a, @Nullable String b) {
        return StringUtils.equalsIgnoreCase(stripExe(a), stripExe(b));
    }

    /** Whether {@code app} is one of {@code names}. */
    static boolean contains(Set<String> names, String app) {
        return names.stream().anyMatch(name -> same(name, app));
    }

    private static String stripExe(@Nullable String value) {
        return StringUtils.removeEndIgnoreCase(StringUtils.trimToEmpty(value), ".exe");
    }

    private static CommandVolumeProcess create(List<String> names, @Nullable CommandVolumeProcess like) {
        if (like == null) {
            return new CommandVolumeProcess(List.copyOf(names), "", false, DialCommandParams.DEFAULT);
        }
        return new CommandVolumeProcess(List.copyOf(names), like.getDevice(), like.isUnMuteOnVolumeChange(), like.getDialParams());
    }
}
