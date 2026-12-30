package com.getpcpanel.platform.process;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

import org.apache.commons.lang3.StringUtils;
import org.apache.commons.lang3.math.NumberUtils;
import org.eclipse.microprofile.config.ConfigProvider;

import javax.annotation.Nullable;

import com.getpcpanel.platform.IProcessHelper;
import com.getpcpanel.platform.LinuxBuild;
import com.getpcpanel.rest.model.dto.GnomeFocusDto;
import com.getpcpanel.util.os.FlatpakHost;
import com.getpcpanel.util.os.ProcessHelper;

import io.quarkus.arc.Unremovable;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.Priority;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Inject;
import lombok.Getter;
import lombok.extern.log4j.Log4j2;
import one.util.streamex.StreamEx;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

@Log4j2
@ApplicationScoped
@Unremovable // resolved via CdiHelper.getBean(IProcessHelper) for screen share — keep even if no @Inject point remains
@LinuxBuild
public class LinuxProcessHelper implements IProcessHelper {
    @Inject
    ProcessHelper processHelper;
    @Inject
    GnomeFocus gnome;
    @Inject
    GnomeExtension gnomeExtension;
    @Inject
    KwinFocus kwin;
    @Inject
    DesktopWindows desktopWindows;

    @Override
    public OptionalInt foregroundPid() {
        var pid = getActiveProcessPid();
        return pid > 0 ? OptionalInt.of(pid) : OptionalInt.empty();
    }

    @PostConstruct
    void logResolvedTools() {
        for (var tool : Tool.values()) {
            var command = tool.command();
            log.info("Active window tool {} command: {} (present: {})", tool.tool, command, tool.available(processHelper, command));
        }
    }

    public int getActiveProcessPid() {
        return getActiveWindow().map(ActiveWindow::pid).orElse(-1);
    }

    public @Nullable String getActiveProcess() {
        return getActiveWindow().map(ActiveWindow::process).orElse(null);
    }

    /**
     * Resolves the focused window in a single tool invocation and exposes every identifier we can use to match
     * it against a PulseAudio/PipeWire stream:
     * <ul>
     *   <li>the host process name (from {@code ps -o comm});</li>
     *   <li>for Flatpak apps, the sandbox application id (from {@code /proc/<pid>/root/.flatpak-info}), which
     *       equals the stream's {@code pipewire.access.portal.app_id} - sandboxed apps report a sandbox-internal
     *       PID and often no process metadata to PipeWire, so the host process name never matches (see #88);</li>
     *   <li>the window class and the window name (#96). Proton/Wine games are a problem case: their stream is
     *       reported as {@code <game>.exe} but the host process name often does not match it - it may be a wrapper
     *       (gamescope/reaper), in a different PID namespace, or {@code comm}-truncated to 15 chars for long names.
     *       Raw-wine/Lutris games set the window class to the exe name; Steam overwrites it with
     *       {@code steam_app_<id>} but leaves the window name as the game title (e.g. "Deadlock"), which matches
     *       {@code deadlock.exe} once a trailing {@code .exe} is ignored (see {@code SndCtrlPulseAudio.matches}).</li>
     * </ul>
     * The pid/class/name come from one chained call (e.g. {@code getactivewindow getwindowpid getwindowclassname
     * getwindowname}) so a per-knob-tick focus volume change spawns a single helper process, not three.
     */
    public Optional<ActiveWindow> getActiveWindow() {
        // Resolving the focused window spawns a helper process (kdotool/xdotool) plus `ps` - ~40ms total. A
        // single focus-volume knob tick resolves it up to three times (the overlay's show/skip check, the
        // redirector/skip decision, and the actual stream match), and a fast slider sweep fires dozens of
        // ticks; one of those resolutions runs synchronously on the HID input thread, so the per-tick cost
        // would throttle event delivery and the volume would crawl behind the slider. The focused window
        // cannot meaningfully change within such a burst, so the burst shares one lookup, across threads too.
        // The reuse is short enough that a genuine focus change is reflected on the next tick.
        return activeWindow.get();
    }

    private final SharedLookup<ActiveWindow> activeWindow = new SharedLookup<>(this::resolveActiveWindow, TimeUnit.MILLISECONDS.toNanos(200));
    private final FocusFailures focusFailures = new FocusFailures();

    /** One resolution attempt across every tool, not shared with other callers. Also refreshes {@link #toolStatus}. */
    private Optional<ActiveWindow> resolveActiveWindow() {
        var result = askDesktop()
                .or(() -> desktopAnswered() ? Optional.empty() : toolWindow());
        if (result.isPresent()) {
            focusFailures.resolved();
        } else if (!nothingIsFocused()) {
            warnFocusUnavailable();
        }
        return result;
    }

    private Optional<ActiveWindow> toolWindow() {
        return getActiveWindow(Tool.HyprCtl)
                .or(() -> getActiveWindow(Tool.KDoTool))
                .or(() -> getActiveWindow(Tool.XDoTool));
    }

    /** What the GNOME Shell extension or PCPanel's script in KWin said last; null on other desktops. */
    private volatile @Nullable FocusAnswer desktopAnswer;

    private Optional<ActiveWindow> askDesktop() {
        FocusAnswer answer = null;
        if (GnomeFocus.isSession()) {
            answer = gnome.ask();
        } else if (KwinFocus.isSession()) {
            answer = kwin.ask();
        }
        desktopAnswer = answer;
        return Optional.ofNullable(answer).map(FocusAnswer::window)
                       .map(w -> new ActiveWindow(w.pid(), processName(w.pid()), flatpakAppId(w.pid()), w.windowClass(), w.title()));
    }

    /** Its answer that nothing is in front counts: xdotool on a Wayland session would name an XWayland window that isn't. */
    private boolean desktopAnswered() {
        var answer = desktopAnswer;
        return answer != null && answer.answered();
    }

    private String desktopDetail() {
        var answer = desktopAnswer;
        return answer == null ? "not tried" : answer.detail();
    }

    void onFrontWindowChanged(@Observes @Priority(1) FrontWindowChangedEvent event) {
        activeWindow.forget();
    }

    /** {@link #toolStatus} value for a tool that did its job and reported that no window is focused. */
    private static final String NOTHING_FOCUSED = "no window is focused";

    /**
     * Whether a tool answered the question and the answer was simply that nothing is focused. Resolving no
     * window then says nothing about the configuration, so it must not raise {@link #warnFocusUnavailable()}:
     * focus on an empty workspace or a layer surface (launcher, notification, lock screen) is normal. Only
     * hyprctl, the GNOME Shell extension and the script in KWin distinguish the two cases: hyprctl answers {@code {}},
     * while a silent kdotool/xdotool may equally mean the desktop refused.
     */
    private boolean nothingIsFocused() {
        return desktopAnswered() || NOTHING_FOCUSED.equals(toolStatus.get(Tool.HyprCtl));
    }

    /** Whether kdotool ran without an error and named no window: on KDE that may just mean that none is focused. */
    private boolean kdotoolReportedNoWindow() {
        return isKdeSession() && toolStatus.getOrDefault(Tool.KDoTool, "").endsWith(NO_WINDOW_REPORTED);
    }

    // xdotool only learned `getwindowclassname` in 2021 (jordansissel/xdotool#247); older builds - e.g. the
    // 3.20160805 that still ships on Linux Mint/Cinnamon - abort the whole chained invocation on the unknown
    // subcommand and print nothing (#112). kdotool always supports it. Probe optimistically and, if a tool says
    // it doesn't know it, remember that, so every later tick skips the doomed command and only loses the
    // (fallback-only) window class - PID matching, the robust path, is unaffected.
    private final Map<Tool, Boolean> windowClassSupported = new ConcurrentHashMap<>();

    /**
     * Why each tool did or didn't resolve the focused window on its last attempt. A tool being installed says
     * nothing about whether it works here - inside the Flatpak both "tools" always exist (kdotool is bundled,
     * xdotool is a {@code flatpak-spawn --host} shim), so presence alone can never explain a silent failure.
     * This is what {@link #focusDiagnostics()} reports and what the throttled warning quotes (#151).
     */
    private final Map<Tool, String> toolStatus = new ConcurrentHashMap<>();

    private Optional<ActiveWindow> getActiveWindow(Tool tool) {
        var command = tool.command();
        var unusable = tool.sessionMismatch();
        if (unusable != null) {
            toolStatus.put(tool, unusable);
            return Optional.empty();
        }
        if (!tool.available(processHelper, command)) {
            toolStatus.put(tool, "not installed (" + command + ")");
            return Optional.empty();
        }
        if (tool == Tool.HyprCtl) {
            return queryHyprlandWindow(tool, command);
        }
        var withClass = windowClassSupported.getOrDefault(tool, Boolean.TRUE);
        var answer = queryActiveWindow(tool, command, withClass);
        // An older xdotool takes the word for a window number and fails on window 0, as it also does while nothing is
        // focused. Only finding the window without it tells the two apart.
        if (withClass && answer.window().isEmpty() && (answer.output().lacksWindowClass() || tool == Tool.XDoTool && answer.output().exitCode() > 0)) {
            var unsupported = answer.output().lacksWindowClass();
            answer = queryActiveWindow(tool, command, false);
            if (unsupported || answer.window().isPresent()) {
                windowClassSupported.put(tool, Boolean.FALSE);
                log.info("{} does not support 'getwindowclassname' (pre-2021); omitting it from focus matching - "
                        + "PID-based matching is unaffected.", tool.tool);
            }
        } else if (tool == Tool.KDoTool && answer.window().isEmpty() && answer.output().exitCode() > 0) {
            // Another program's KWin script can make a single call fail, which the next one doesn't.
            answer = queryActiveWindow(tool, command, withClass);
        }
        return answer.window();
    }

    private record WindowAnswer(Optional<ActiveWindow> window, CommandOutput output) {
    }

    private WindowAnswer queryActiveWindow(Tool tool, String command, boolean withClass) {
        CommandOutput output;
        try {
            var line = StreamEx.of(command).append(windowQuerySubcommands(withClass)).toArray(String[]::new);
            output = tool == Tool.KDoTool ? runKdotool(line) : run(line);
        } catch (Exception e) {
            toolStatus.put(tool, "could not be started: " + e);
            log.error("Unable to resolve active window with {}", tool.tool, e);
            return new WindowAnswer(Optional.empty(), new CommandOutput(EXIT_NOT_STARTED, List.of(), ""));
        }
        var pid = NumberUtils.toInt(line(output.stdout(), 0), -1);
        if (pid == -1) {
            // The tool ran but told us nothing. Its stderr is the only thing that says why (no KWin on a
            // non-KDE desktop, no X11 display on Wayland, a missing host binary behind the Flatpak shim),
            // so keep it rather than discarding it into a silent empty Optional.
            toolStatus.put(tool, command + ": " + output.failureDetail());
            return new WindowAnswer(Optional.empty(), output);
        }
        toolStatus.put(tool, "resolved the focused window (pid " + pid + ")");
        var windowClass = withClass ? StringUtils.trimToNull(line(output.stdout(), 1)) : null;
        var windowName = StringUtils.trimToNull(line(output.stdout(), withClass ? 2 : 1));
        return new WindowAnswer(Optional.of(new ActiveWindow(pid, processName(pid), flatpakAppId(pid), windowClass, windowName)), output);
    }

    private Optional<ActiveWindow> queryHyprlandWindow(Tool tool, String command) {
        CommandOutput output;
        try {
            output = run(command, "-j", "activewindow");
        } catch (Exception e) {
            toolStatus.put(tool, "could not be started: " + e);
            log.error("Unable to resolve active window with {}", tool.tool, e);
            return Optional.empty();
        }
        var answer = readHyprlandWindow(String.join("", output.stdout()));
        if (answer.nothingFocused()) {
            toolStatus.put(tool, NOTHING_FOCUSED);
            return Optional.empty();
        }
        var window = answer.window();
        if (window == null) {
            toolStatus.put(tool, command + ": " + output.failureDetail());
            return Optional.empty();
        }
        toolStatus.put(tool, "resolved the focused window (pid " + window.pid() + ")");
        return Optional.of(new ActiveWindow(window.pid(), processName(window.pid()), flatpakAppId(window.pid()),
                window.windowClass(), window.title()));
    }

    private static final ObjectMapper HYPRCTL_JSON = JsonMapper.builderWithJackson2Defaults().build();

    /**
     * What {@code hyprctl -j activewindow} said, which is three-valued. {@code {}} (or an absent pid) is
     * Hyprland <em>answering</em> that nothing is focused right now - an empty workspace, or focus held by a
     * layer surface such as a launcher, a notification or the lock screen. That is a normal, transient state
     * on a working setup, and telling it apart from output we could not read at all is the point: only the
     * latter means focused-window detection is broken here.
     */
    static HyprlandAnswer readHyprlandWindow(String json) {
        if (StringUtils.isBlank(json)) {
            return HyprlandAnswer.UNREADABLE;
        }
        JsonNode root;
        try {
            root = HYPRCTL_JSON.readTree(json);
        } catch (JacksonException e) {
            log.debug("Could not parse hyprctl activewindow output", e);
            return HyprlandAnswer.UNREADABLE;
        }
        var pid = root.path("pid").asInt(-1);
        if (pid <= 0) {
            return HyprlandAnswer.NOTHING_FOCUSED;
        }
        return HyprlandAnswer.of(new HyprlandWindow(pid, StringUtils.trimToNull(root.path("class").asString(null)),
                StringUtils.trimToNull(root.path("title").asString(null))));
    }

    /** A focused {@code window}, or - when there is none - whether hyprctl said so or could not be read. */
    record HyprlandAnswer(@Nullable HyprlandWindow window, boolean nothingFocused) {
        static final HyprlandAnswer UNREADABLE = new HyprlandAnswer(null, false);
        static final HyprlandAnswer NOTHING_FOCUSED = new HyprlandAnswer(null, true);

        static HyprlandAnswer of(HyprlandWindow window) {
            return new HyprlandAnswer(window, false);
        }
    }

    record HyprlandWindow(int pid, @Nullable String windowClass, @Nullable String title) {
    }

    /**
     * The chained active-window subcommands, in output order. {@code getwindowclassname} (a #96 fallback
     * identifier for Wine/Steam games) is dropped when a tool can't parse it, so the universally supported
     * pid+name still resolve - see {@link #getActiveWindow(Tool)}.
     */
    static String[] windowQuerySubcommands(boolean withClass) {
        return withClass
                ? new String[] { "getactivewindow", "getwindowpid", "getwindowclassname", "getwindowname" }
                : new String[] { "getactivewindow", "getwindowpid", "getwindowname" };
    }

    private static @Nullable String line(List<String> lines, int index) {
        return index < lines.size() ? lines.get(index) : null;
    }

    private static final int PID_WIDTH = 10;
    private static final int NAME_WIDTH = 15;

    @Override
    public List<RunningProgram> programs() {
        try {
            return parsePrograms(run(FlatpakHost.command("ps", "-ww", "-u", System.getProperty("user.name"), "--sort=pid", "-o",
                    "pid:" + PID_WIDTH + "=,ppid:" + PID_WIDTH + "=,comm:" + NAME_WIDTH + "=,args=")).stdout());
        } catch (Exception e) {
            log.debug("Unable to list the running programs", e);
            return List.of();
        }
    }

    @Override
    public List<String> openWebApps() {
        return desktopWindows.list().map(LinuxProcessHelper::webApps).orElse(List.of());
    }

    static List<String> webApps(List<DesktopWindows.DesktopWindow> windows) {
        return StreamEx.of(windows).map(DesktopWindows.DesktopWindow::windowClass).filter(WebApps::isWebApp).distinct().toList();
    }

    /** Reads {@code ps}' columns by width, as a process's name can hold spaces. */
    static List<RunningProgram> parsePrograms(List<String> lines) {
        var name = 2 * (PID_WIDTH + 1);
        var command = name + NAME_WIDTH + 1;
        return StreamEx.of(lines)
                       .filter(l -> l.length() > command && NumberUtils.isDigits(l.substring(0, PID_WIDTH).strip()) && NumberUtils.isDigits(l.substring(PID_WIDTH + 1, name).strip()))
                       .map(l -> new RunningProgram(Long.parseLong(l.substring(0, PID_WIDTH).strip()), Long.parseLong(l.substring(PID_WIDTH + 1, name).strip()),
                               l.substring(name, name + NAME_WIDTH).strip(), l.substring(command).strip()))
                       .toList();
    }

    private @Nullable String processName(int pid) {
        try {
            return lineFrom(FlatpakHost.command("ps", "-p", String.valueOf(pid), "-o", "comm="));
        } catch (Exception e) {
            log.error("Unable to resolve process name for pid {}", pid, e);
            return null;
        }
    }

    /**
     * Reads the Flatpak application id of a host process, if it is a Flatpak. Each Flatpak instance
     * has a {@code .flatpak-info} ini file at the root of its sandbox; from the host it is reachable
     * at {@code /proc/<hostpid>/root/.flatpak-info}, with the app id under {@code [Application] name=}.
     */
    private @Nullable String flatpakAppId(int pid) {
        var path = "/proc/" + pid + "/root/.flatpak-info";
        try {
            // When PCPanel itself runs inside the Flatpak sandbox the active window's host PID belongs to a
            // different PID namespace, so the file must be read on the host (like pactl/kdotool are). Outside
            // a sandbox just read it directly.
            List<String> lines;
            if (FlatpakHost.inSandbox()) {
                lines = run(FlatpakHost.command("cat", path)).stdout();
            } else if (Files.isReadable(Path.of(path))) {
                lines = Files.readAllLines(Path.of(path));
            } else {
                return null;
            }
            return parseFlatpakAppId(lines);
        } catch (Exception e) {
            log.debug("Could not read {} for flatpak app id", path, e);
            return null;
        }
    }

    static @Nullable String parseFlatpakAppId(List<String> lines) {
        var inApplication = false;
        for (var line : lines) {
            var trimmed = line.trim();
            if (trimmed.startsWith("[")) {
                inApplication = "[Application]".equals(trimmed);
            } else if (inApplication && trimmed.startsWith("name=")) {
                return StringUtils.trimToNull(trimmed.substring("name=".length()));
            }
        }
        return null;
    }

    /** A tool that finds and raises windows on this desktop, and the command that runs it. */
    public record WindowTool(Kind kind, String command) {
        public enum Kind { HYPRCTL, KDOTOOL, XDOTOOL }
    }

    /**
     * The window tool for this desktop, chosen as the focused-window lookup chooses: hyprctl on Hyprland, kdotool on
     * KDE Plasma (Wayland and X11), else xdotool. The command resolves the same way (configured path, the copy bundled
     * next to the executable, then {@code PATH}), so in the Flatpak it is the sandboxed kdotool or a host wrapper.
     */
    public WindowTool windowTool() {
        if (isHyprlandSession()) {
            return new WindowTool(WindowTool.Kind.HYPRCTL, Tool.HyprCtl.command());
        }
        if (isKdeSession()) {
            return new WindowTool(WindowTool.Kind.KDOTOOL, Tool.KDoTool.command());
        }
        return new WindowTool(WindowTool.Kind.XDOTOOL, Tool.XDoTool.command());
    }

    /**
     * HYPRLAND_INSTANCE_SIGNATURE is the definitive signal, but it is only there when the session put it in
     * our environment — a D-Bus/systemd-activated launch has neither it nor any other Hyprland variable,
     * because Hyprland does not run {@code dbus-update-activation-environment} by default.
     * XDG_CURRENT_DESKTOP survives that route, so it is the backstop.
     */
    private static boolean isHyprlandSession() {
        return StringUtils.isNotBlank(System.getenv("HYPRLAND_INSTANCE_SIGNATURE"))
                || StringUtils.containsIgnoreCase(System.getenv("XDG_CURRENT_DESKTOP"), "Hyprland");
    }

    private static boolean isKdeSession() {
        return KwinFocus.isSession();
    }

    private static final long WARN_LOG_INTERVAL_MS = 5L * 60 * 1000;
    private volatile long lastNoToolWarnAt;

    /**
     * Focus volume and the other focused-window features need a helper that can name the focused window.
     * Four desktops can be served: KDE Plasma (PCPanel's own script in KWin, see {@link KwinFocus}, else kdotool, on both
     * Wayland and X11), Hyprland (hyprctl, over its own IPC socket), GNOME (PCPanel's own shell extension, see
     * {@link GnomeExtension}, as {@code org.gnome.Shell.Introspect} is allow-listed to the xdg-desktop-portal
     * implementations) and any X11 session (xdotool). The remaining Wayland sessions have no API to use. So this is a supported-configuration problem far more often than
     * an installation problem. Hyprland's is a compositor-specific API, not a Wayland protocol, so it says
     * nothing about wlroots compositors in general.
     *
     * <p>A tool being installed says nothing: inside the Flatpak kdotool is bundled and xdotool is a
     * {@code flatpak-spawn} shim, so both are there on every desktop (#151). So this goes by the resolution failing,
     * and quotes what each tool actually said. The log has every failure (throttled); the desktop popup waits until
     * {@link FocusFailures} says it isn't a passing one.
     */
    private void warnFocusUnavailable() {
        var now = System.currentTimeMillis();
        if (now - lastNoToolWarnAt > WARN_LOG_INTERVAL_MS) {
            lastNoToolWarnAt = now;
            log.warn("Could not resolve the focused window - focus volume and the focused-app features need it. "
                    + "{}. Tools: {}. Focused-window detection needs KDE Plasma (kdotool, bundled with the "
                    + ".deb/AppImage/Flatpak), Hyprland (hyprctl), GNOME (PCPanel's extension, Settings > General) "
                    + "or an X11 session (xdotool). See pcpanel.app/linux.", describeSession(), describeTools());
        }
        if (kdotoolReportedNoWindow()) {
            focusFailures.inconclusive();
        } else if (focusFailures.failed(System.nanoTime())) {
            sendDesktopNotification("PCPanel: focused-app control unavailable", unavailableReason());
        }
    }

    /** Best-effort desktop popup via notify-send. A missing notify-send is fine - the log line remains the signal. */
    private void sendDesktopNotification(String title, String body) {
        try {
            processHelper.launch(FlatpakHost.command("notify-send", "-a", "PCPanel", title, body));
        } catch (Exception e) {
            log.debug("Could not show desktop notification (notify-send missing?)", e);
        }
    }

    /**
     * The session facts that decide whether focused-window detection can work at all, plus what each tool
     * last reported. A reporter can't be expected to know any of this, and asking for it costs a round trip
     * per issue - so the bug-report bundle carries it (see {@code SystemInfoCollector}). The tools are probed
     * live, so the answer is current even when the user never triggered the feature.
     */
    @Override
    public Map<String, String> focusDiagnostics() {
        var out = new LinkedHashMap<String, String>();
        out.put("desktop", env("XDG_CURRENT_DESKTOP"));
        out.put("session type", env("XDG_SESSION_TYPE"));
        out.put("wayland display", env("WAYLAND_DISPLAY"));
        out.put("x11 display", env("DISPLAY"));
        out.put("flatpak sandbox", FlatpakHost.inSandbox() ? System.getenv("FLATPAK_ID") : "no");

        var window = resolveActiveWindow();
        for (var tool : Tool.values()) {
            out.put(tool.tool + " command", tool.command());
            out.put(tool.tool + " result", toolStatus.getOrDefault(tool, "not tried"));
        }
        out.put("GNOME extension or KWin script", desktopDetail());
        out.put("focused window", window.map(ActiveWindow::describe).orElse("could not be resolved"));
        // Own line, and labeled for what it is, so a reporter reviewing the zip before attaching it to a
        // public issue can see the window title rather than missing it inside a list of identifiers.
        out.put("focused window title", window.map(ActiveWindow::reportableTitle).orElse("n/a"));
        return out;
    }

    /**
     * The actionable half of {@link #focusDiagnostics()}. Which of these cases applies is decided by the
     * session, because that is what decides whether anything <em>can</em> work:
     * <ul>
     *   <li>KDE Plasma — a script in KWin is the supported path, and kdotool is bundled for when that fails, so a failure
     *       here is a real fault and what kdotool printed is the useful part;</li>
     *   <li>Hyprland — hyprctl is the supported path and ships with the compositor, so a failure here is also
     *       a real fault;</li>
     *   <li>GNOME — the shell extension is the supported path, and the user installs it;</li>
     *   <li>an X11 session on any other desktop — xdotool is the supported path, and it is not bundled, so
     *       "install it" is usually the answer;</li>
     *   <li>any other Wayland session — nothing can work, and saying so is kinder than an error that implies
     *       the user misconfigured something (#151).</li>
     * </ul>
     */
    @Override
    public Optional<String> focusUnavailableReason() {
        if (getActiveWindow().isPresent()) {
            return Optional.empty();
        }
        if (nothingIsFocused()) {
            return Optional.of("No window is focused right now, so there is no focused app to control. "
                    + "Focus a window and try again.");
        }
        return Optional.of(unavailableReason());
    }

    private String unavailableReason() {
        if (GnomeFocus.isSession()) {
            return gnomeReason(gnomeExtension.state(), desktopDetail());
        }
        return focusUnavailableReason(env("XDG_CURRENT_DESKTOP"), System.getenv("DISPLAY"),
                toolDetail(Tool.KDoTool), toolDetail(Tool.XDoTool), toolDetail(Tool.HyprCtl));
    }

    /** The step that is left before the extension can answer. */
    static String gnomeReason(GnomeFocusDto state, String detail) {
        if (state.running()) {
            return "PCPanel's GNOME extension did not say which app is in front (" + detail + ").";
        }
        if (state.installed()) {
            return "PCPanel's GNOME extension is installed. Log out and in again to start it.";
        }
        return state.unavailable() != null ? state.unavailable()
                : "PCPanel does not know which app is in front yet. Switch on Focused app on GNOME in Settings > General, then log out and in again.";
    }

    static String focusUnavailableReason(String desktop, @Nullable String x11Display, String kdotoolDetail,
            String xdotoolDetail, String hyprctlDetail) {
        if (StringUtils.containsIgnoreCase(desktop, "KDE")) {
            return "kdotool could not read the focused window from KWin (" + kdotoolDetail + ").";
        }
        if (StringUtils.containsIgnoreCase(desktop, "Hyprland")) {
            return "hyprctl could not read the focused window from Hyprland (" + hyprctlDetail + ").";
        }
        if (StringUtils.isNotBlank(x11Display)) {
            return "xdotool could not read the focused window on this X11 session (" + xdotoolDetail
                    + "). Installing xdotool usually fixes this.";
        }
        return "This is a " + desktop + " Wayland session. Only KDE Plasma (via kdotool), Hyprland (via hyprctl), "
                + "GNOME (via PCPanel's extension) and X11 sessions (via xdotool) let an application read the focused window, so the focused-app "
                + "features cannot work here.";
    }

    private String toolDetail(Tool tool) {
        return toolStatus.getOrDefault(tool, "not tried");
    }

    /** One-line summary of why detection may be impossible here, for the warning that a reporter will quote. */
    private static String describeSession() {
        return "desktop=" + env("XDG_CURRENT_DESKTOP") + ", session=" + env("XDG_SESSION_TYPE")
                + ", wayland=" + env("WAYLAND_DISPLAY") + ", x11=" + env("DISPLAY")
                + (FlatpakHost.inSandbox() ? ", flatpak=" + System.getenv("FLATPAK_ID") : "");
    }

    private String describeTools() {
        return StreamEx.of(Tool.values())
                       .map(tool -> tool.tool + " -> " + toolStatus.getOrDefault(tool, "not tried"))
                       .append("GNOME extension or KWin script -> " + desktopDetail())
                       .joining("; ");
    }

    private static String env(String name) {
        return StringUtils.defaultIfBlank(System.getenv(name), "unset");
    }

    /**
     * Resolves a tool bundled next to our own executable (the .deb/AppImage/Flatpak ship kdotool there,
     * beside the companion {@code *.so} libraries), or {@code null} when there is no such sibling - e.g.
     * in dev mode where the running executable is the JVM, not the PCPanel binary.
     */
    private static @Nullable String bundledSibling(String name) {
        return ProcessHandle.current().info().command()
                            .map(Path::of)
                            .map(Path::getParent)
                            .filter(Objects::nonNull)
                            .map(dir -> dir.resolve(name))
                            .filter(Files::isExecutable)
                            .map(Path::toString)
                            .orElse(null);
    }

    private @Nullable String lineFrom(String... cmd) throws IOException {
        var lines = run(cmd).stdout();
        return lines.isEmpty() ? null : lines.get(0);
    }

    /** How long a helper gets before it is killed, so a wedged tool can't stall the HID input thread forever. */
    private static final long COMMAND_TIMEOUT_MS = 3000;
    private static final int MAX_STDERR_CHARS = 400;
    private static final int EXIT_TIMED_OUT = -1;
    private static final int EXIT_INTERRUPTED = -2;
    private static final int EXIT_NOT_STARTED = -3;
    private static final String NO_WINDOW_REPORTED = "no window reported";

    /**
     * Runs a helper and keeps everything needed to explain a failure: stdout, the exit code, and stderr, which is
     * what tells a non-working tool from a working one that found no window.
     */
    CommandOutput run(String... cmd) throws IOException {
        return output(() -> processHelper.run(Duration.ofMillis(COMMAND_TIMEOUT_MS), ProcessHelper.PARSEABLE_OUTPUT, cmd));
    }

    private CommandOutput runKdotool(String... cmd) throws IOException {
        return output(() -> Kdotool.run(processHelper, Duration.ofMillis(COMMAND_TIMEOUT_MS), ProcessHelper.PARSEABLE_OUTPUT, cmd));
    }

    private interface Execution {
        ProcessHelper.Result run() throws IOException, InterruptedException;
    }

    private static CommandOutput output(Execution execution) throws IOException {
        try {
            var result = execution.run();
            var stderr = StringUtils.abbreviate(StringUtils.trimToEmpty(String.join(" ", result.stderr())), MAX_STDERR_CHARS);
            if (result.timedOut()) {
                return new CommandOutput(EXIT_TIMED_OUT, List.of(), stderr); // A killed tool's partial answer is not one.
            }
            return new CommandOutput(result.exitCode(), result.stdout(), stderr);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new CommandOutput(EXIT_INTERRUPTED, List.of(), "");
        }
    }

    /** A helper invocation's full outcome — stdout is the answer, the rest is why there wasn't one. */
    record CommandOutput(int exitCode, List<String> stdout, String stderr) {
        /** The tool refused the chain because it doesn't know {@code getwindowclassname}, rather than failing for any other reason. */
        boolean lacksWindowClass() {
            return exitCode != 0 && StringUtils.containsIgnoreCase(stderr, "unknown command: getwindowclassname");
        }

        /** Why this invocation produced nothing usable, phrased for a log line or a bug report. */
        String failureDetail() {
            var reason = switch (exitCode) {
                case EXIT_TIMED_OUT -> "timed out after " + COMMAND_TIMEOUT_MS + "ms";
                case EXIT_INTERRUPTED -> "interrupted";
                case EXIT_NOT_STARTED -> "could not be started";
                case 0 -> NO_WINDOW_REPORTED;
                default -> "exit " + exitCode;
            };
            return StringUtils.isBlank(stderr) ? reason : reason + " - " + stderr;
        }
    }

    /**
     * The resolved active window. {@link #identifiers()} returns every string we can match a stream
     * against; {@link #primaryIdentifier()} is the best single name for display / icon lookup,
     * preferring the Flatpak id so sandboxed apps resolve correctly.
     */
    public record ActiveWindow(int pid, @Nullable String process, @Nullable String flatpakAppId, @Nullable String windowClass,
                               @Nullable String windowName) {
        public Set<String> identifiers() {
            return StreamEx.of(process, flatpakAppId, windowClass, windowName).filter(StringUtils::isNotBlank).toSet();
        }

        public @Nullable String primaryIdentifier() {
            return StringUtils.firstNonBlank(flatpakAppId, process, windowClass, windowName);
        }

        /**
         * The window's identifying names, minus the window title. The title is reported separately by
         * {@link #reportableTitle()} rather than folded in here: a bug-report bundle is meant to be attached
         * to a public issue, and a title names whatever document, page or conversation happened to be focused.
         * Keeping it on its own labeled line means someone reviewing the zip can actually see it.
         */
        public String describe() {
            return "pid " + pid + " "
                    + StreamEx.of(process, flatpakAppId, windowClass).filter(StringUtils::isNotBlank).toSet();
        }

        /**
         * The window title, for the diagnostics section. Kept (rather than dropped) because for Wine/Proton
         * and Steam games it <em>is</em> the identifier a stream is matched on — the class is overwritten with
         * {@code steam_app_<id>} while the title stays the game's name (#96) — so without it those reports
         * can't be diagnosed. Truncated, because the diagnostic value is in the first few words and the rest
         * is just more of someone's private business on a public issue.
         */
        public String reportableTitle() {
            return StringUtils.isBlank(windowName) ? "(none)" : '"' + StringUtils.abbreviate(windowName, 60) + '"';
        }
    }

    @Getter
    private enum Tool {
        XDoTool("xdotool"),
        KDoTool("kdotool"),
        HyprCtl("hyprctl");

        private final String tool;

        Tool(String tool) {
            this.tool = tool;
        }

        /** hyprctl is tried first, so on any other desktop it must be skipped without spawning it every focus poll. */
        private @Nullable String sessionMismatch() {
            if (this != HyprCtl || isHyprlandSession()) {
                return null;
            }
            return "not a Hyprland session";
        }

        private String command() {
            var configured = resolveHomeRelativePath(
                    ConfigProvider.getConfig().getOptionalValue("linux.commands." + tool, String.class).orElse(tool));
            // An explicit path override (contains a path separator, e.g. ~/.cargo/bin/kdotool) is honored
            // verbatim. For a bare command name, prefer a copy bundled next to our own executable over the
            // bare PATH lookup, so focus volume works out of the box on KDE without a system-wide install.
            if (configured.indexOf(File.separatorChar) >= 0) {
                return configured;
            }
            return Optional.ofNullable(bundledSibling(configured)).orElse(configured);
        }

        /**
         * Whether the command exists. Note that this says nothing about whether it can do its job here:
         * inside the Flatpak kdotool is bundled and xdotool is a host-spawn shim, so both are always
         * "available" even on a desktop where neither can resolve anything - see {@link #toolStatus}.
         */
        private boolean available(ProcessHelper processes, String command) {
            var available = ProcessConditionalHelper.isProcessAvailable(processes, command);
            log.debug("Active Window tool {} command {} enabled: {}", tool, command, available);
            return available;
        }

        private static String resolveHomeRelativePath(String process) {
            var userHome = System.getProperty("user.home");
            if ("~".equals(process)) {
                return userHome;
            }
            if (process.startsWith("~/")) {
                return userHome + process.substring(1);
            }
            return process;
        }
    }
}
