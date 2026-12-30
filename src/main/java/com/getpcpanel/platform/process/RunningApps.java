package com.getpcpanel.platform.process;

import java.io.File;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Stream;

import javax.annotation.Nullable;
import org.apache.commons.lang3.StringUtils;

import com.getpcpanel.integration.IntegrationStateChanged.Source;
import com.getpcpanel.integration.StateChangedEvent;
import com.getpcpanel.platform.IProcessHelper;
import com.getpcpanel.platform.IProcessHelper.RunningProgram;
import com.getpcpanel.util.concurrent.AskedReader;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Event;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;

import one.util.streamex.StreamEx;

/**
 * The names of the programs that run, lower case and without {@code .exe}, and the open web apps by their window class
 * ({@link WebApps}), read every few seconds while something asks.
 */
@ApplicationScoped
public class RunningApps {
    private static final long EVERY_MS = 3_000;
    /** A process's own name is cut off at this length on Linux. */
    private static final int SHORT_NAME = 15;

    @Inject Instance<IProcessHelper> processes;
    @Inject @Nullable Event<StateChangedEvent> changed;
    private final AskedReader<Set<String>> names = new AskedReader<>("running-apps", EVERY_MS, Set.of(), this::readAll, this::fireChanged);

    private void fireChanged() {
        if (changed != null) {
            changed.fire(new StateChangedEvent(Source.apps));
        }
    }

    public Set<String> names() {
        return names.get();
    }

    public boolean isRunning(String app) {
        return names.get().contains(key(app));
    }

    /** Reads the programs at once, for an action that is about to start one. */
    public boolean runsNow(String app) {
        return (WebApps.isWebApp(app) ? webApps() : read()).contains(key(app));
    }

    public boolean awaitFirst(long millis) {
        return names.awaitFirst(millis);
    }

    static String key(String app) {
        return StringUtils.removeEnd(StringUtils.trimToEmpty(app).toLowerCase(Locale.ROOT), ".exe");
    }

    private Set<String> readAll() {
        var result = new TreeSet<>(read());
        result.addAll(webApps());
        return result;
    }

    private Set<String> webApps() {
        return processes.isResolvable() ? names(processes.get().openWebApps().stream()) : Set.of();
    }

    private Set<String> read() {
        var programs = processes.isResolvable() ? processes.get().programs() : List.<RunningProgram>of();
        return programs.isEmpty() ? names(ProcessHandle.allProcesses().map(p -> p.info().command().orElse(null)).filter(Objects::nonNull)) : ofPrograms(programs);
    }

    /** By the command each was started with, and by a name of its own (an app that set one). */
    static Set<String> ofPrograms(Collection<RunningProgram> programs) {
        return names(programs.stream().flatMap(RunningApps::commandsOf));
    }

    /**
     * The processes to end {@code app} by, known by the same names as {@link #isRunning} does: not the ones another process of the app
     * started. Those end with it, and an app can crash on losing them first, as Chromium does without its GPU process.
     */
    public static List<Long> pidsOf(String app, Collection<RunningProgram> programs) {
        var parents = StreamEx.of(programs).toMap(RunningProgram::pid, RunningProgram::parent, (a, b) -> a);
        var pids = StreamEx.of(programs).filter(p -> names(commandsOf(p)).contains(key(app))).map(RunningProgram::pid).toCollection(LinkedHashSet::new);
        return StreamEx.of(pids).filter(pid -> StreamEx.iterate(parents.get(pid), Objects::nonNull, parents::get).limit(parents.size()).noneMatch(pids::contains)).toList();
    }

    private static Stream<String> commandsOf(RunningProgram program) {
        var command = StringUtils.substringBefore(program.command(), ' ');
        var file = new File(command).getName();
        var cut = program.name().length() >= SHORT_NAME && file.startsWith(program.name());
        return cut ? Stream.of(command) : Stream.of(command, program.name());
    }

    private static Set<String> names(Stream<String> commands) {
        var result = new TreeSet<String>();
        commands.map(c -> key(StringUtils.substringAfterLast("/" + c.replace('\\', '/'), "/"))).filter(StringUtils::isNotBlank).forEach(result::add);
        return result;
    }
}
