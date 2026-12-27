package com.getpcpanel.rest;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.apache.commons.lang3.StringUtils;
import org.apache.commons.lang3.SystemUtils;
import org.eclipse.microprofile.config.inject.ConfigProperty;

import com.getpcpanel.alerts.NotificationWatch;
import com.getpcpanel.device.provider.pcpanel.LinuxPanelAccess;
import com.getpcpanel.platform.autostart.Autostart;
import com.getpcpanel.platform.autostart.LinuxAutostart;
import com.getpcpanel.platform.autostart.WindowsAutostart;
import com.getpcpanel.platform.process.DesktopWindows;
import com.getpcpanel.platform.process.GnomeExtension;
import com.getpcpanel.rest.SystemResource.ErrorDto;
import com.getpcpanel.rest.model.dto.AutostartRequestDto;
import com.getpcpanel.rest.model.dto.AutostartStateDto;
import com.getpcpanel.rest.model.dto.GnomeFocusDto;
import com.getpcpanel.rest.model.dto.GnomeFocusRequestDto;
import com.getpcpanel.rest.model.dto.PanelAccessDto;
import com.getpcpanel.rest.model.dto.PanelAllowDto;
import com.getpcpanel.rest.model.dto.PlatformLimitsDto;
import com.getpcpanel.sleepdetection.LinuxSystemEventService;
import com.getpcpanel.util.version.AutoUpdateService;

import jakarta.annotation.Nullable;
import jakarta.annotation.PostConstruct;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.PUT;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import lombok.extern.log4j.Log4j2;

/**
 * Reports the host platform so the UI can hide platform-specific integrations, plus the running
 * app version (so the UI doesn't hardcode it). This must come from the backend (where the device +
 * integrations actually run), not the browser — the UI may be opened from another machine on the
 * network. Voicemeeter, SteelSeries Sonar and Elgato Stream Deck are Windows-only; Elgato Wave Link is Windows/macOS only.
 */
@Log4j2
@jakarta.ws.rs.Path("/api/platform")
@ApplicationScoped
@Produces(MediaType.APPLICATION_JSON)
public class PlatformResource {

    @Inject AutoUpdateService autoUpdate;
    @Inject WindowsAutostart windowsAutostart;
    @Inject LinuxAutostart linuxAutostart;
    @Inject LinuxPanelAccess panelAccess;
    @Inject NotificationWatch notificationWatch;
    /** Linux builds only. */
    @Inject Instance<LinuxSystemEventService> linuxSystemEvents;
    /** Linux builds only. */
    @Inject Instance<GnomeExtension> gnomeExtension;

    @ConfigProperty(name = "quarkus.application.version", defaultValue = "dev")
    String version;

    /** Resolved once at startup; only set for local (SNAPSHOT) builds, else null. */
    @Nullable private String branch;
    /** Short HEAD commit of a local build, so the running build is identifiable in the UI; null for releases. */
    @Nullable private String commit;

    /**
     * @param sensors    whether hardware sensors can be read ({@code {{ sensor.… }}})
     * @param appPlaying whether an app that plays sound can be told apart ({@code {{ audio.app.….playing }}})
     * @param media      whether the media players tell their state, title and artist ({@code {{ media.… }}})
     * @param listsWindows whether this is a Linux desktop that can list all its windows to PCPanel ({@code Save.windowTitles})
     */
    public record PlatformInfo(String os, boolean voicemeeter, boolean waveLink, boolean sonar, boolean streamDeck, boolean flatpak, boolean autoUpdate, String version, @Nullable String branch, @Nullable String commit,
                               boolean sensors, boolean appPlaying, boolean media, boolean listsWindows) {
    }

    @PostConstruct
    void init() {
        // Show the git branch + commit only for local/unreleased (SNAPSHOT) builds, so several dev
        // instances (e.g. one per worktree) can be told apart in the UI and the exact running build is
        // identifiable. Released builds carry a concrete version and report neither.
        if (version != null && version.contains("SNAPSHOT")) {
            branch = detectLocalBranch();
            commit = detectLocalCommit();
        }
    }

    @GET
    public PlatformInfo get() {
        var os = SystemUtils.IS_OS_WINDOWS ? "windows" : SystemUtils.IS_OS_MAC ? "mac" : SystemUtils.IS_OS_LINUX ? "linux" : "other";
        // Running inside the Flatpak sandbox: the UI uses this to warn that Discord's IPC socket is only
        // visible if Discord was already running when PCPanel (and so the sandbox) started.
        var flatpak = StringUtils.isNotBlank(System.getenv("FLATPAK_ID"));
        var readsApps = SystemUtils.IS_OS_WINDOWS || SystemUtils.IS_OS_LINUX;
        return new PlatformInfo(os, SystemUtils.IS_OS_WINDOWS, SystemUtils.IS_OS_WINDOWS || SystemUtils.IS_OS_MAC, SystemUtils.IS_OS_WINDOWS, SystemUtils.IS_OS_WINDOWS, flatpak, autoUpdate.isSupported(), version, branch, commit,
                readsApps, readsApps, readsApps, SystemUtils.IS_OS_LINUX && DesktopWindows.isSession());
    }

    /**
     * What this desktop can't detect. Asking also starts following notifications when nothing else has yet, so a
     * missing dbus-monitor shows up from the second look on.
     */
    @GET
    @jakarta.ws.rs.Path("/limits")
    public PlatformLimitsDto limits() {
        notificationWatch.sources();
        var linux = linuxSystemEvents.isResolvable() ? linuxSystemEvents.get() : null;
        return new PlatformLimitsDto(
                linux == null ? null : linux.screensOffUnavailable(),
                linux == null ? null : linux.lockAndSleepUnavailable(),
                notificationWatch.unavailable());
    }

    /** Whether a PCPanel is plugged in and may be opened, for the help on the start page while none is connected. */
    @GET
    @jakarta.ws.rs.Path("/panel-access")
    public PanelAccessDto panelAccess() {
        return panelAccess.read();
    }

    /** Lets this user open the PCPanel, after Linux asked for their password. Answers once that dialog is done. */
    @POST
    @jakarta.ws.rs.Path("/panel-access/allow")
    public PanelAllowDto allowPanelAccess() {
        return new PanelAllowDto(panelAccess.allow());
    }

    /** The start-at-login registration; {@code supported} is false outside an installed Windows or Linux build. */
    @GET
    @jakarta.ws.rs.Path("/autostart")
    public AutostartStateDto autostart() {
        return registration().state();
    }

    /**
     * Registers or removes the start-at-login entry. 409 when it cannot be changed from here: the
     * Windows installer's elevated scheduled task owns the registration, the build is not an installed
     * one, or the entry can't be written.
     */
    @PUT
    @jakarta.ws.rs.Path("/autostart")
    @Consumes(MediaType.APPLICATION_JSON)
    public Response setAutostart(AutostartRequestDto request) {
        try {
            registration().set(request.enabled());
            return Response.ok(registration().state()).build();
        } catch (Autostart.AutostartException e) {
            log.warn("Starting at login could not be changed: {}", e.getMessage());
            return Response.status(Response.Status.CONFLICT).entity(new ErrorDto(e.getMessage())).build();
        }
    }

    /** The GNOME Shell extension that tells PCPanel which app is in front; {@code supported} is false outside GNOME. */
    @GET
    @jakarta.ws.rs.Path("/gnome-focus")
    public GnomeFocusDto gnomeFocus() {
        return gnomeExtension.isResolvable() ? gnomeExtension.get().state() : new GnomeFocusDto(false, false, false, null);
    }

    /** Installs or removes that extension. 409 when that fails, with why. */
    @PUT
    @jakarta.ws.rs.Path("/gnome-focus")
    @Consumes(MediaType.APPLICATION_JSON)
    public Response setGnomeFocus(GnomeFocusRequestDto request) {
        if (!gnomeFocus().supported()) {
            return Response.status(Response.Status.CONFLICT).entity(new ErrorDto("This is not a GNOME session")).build();
        }
        try {
            if (request.installed()) {
                gnomeExtension.get().install();
            } else {
                gnomeExtension.get().remove();
            }
            return Response.ok(gnomeFocus()).build();
        } catch (IOException e) {
            log.warn("The GNOME Shell extension could not be changed: {}", e.getMessage());
            return Response.status(Response.Status.CONFLICT).entity(new ErrorDto(e.getMessage())).build();
        }
    }

    private Autostart registration() {
        return SystemUtils.IS_OS_LINUX ? linuxAutostart : windowsAutostart;
    }

    /**
     * The git directory of the checkout this build runs from: found from the working directory, else from the executable's
     * folder (a build started from its {@code target} folder), each searched upwards. Null outside a checkout (an installed
     * build).
     */
    @Nullable
    private static Path gitDir() {
        var found = findGitDir(Path.of("").toAbsolutePath());
        if (found == null) {
            var exe = ProcessHandle.current().info().command().map(Path::of).map(Path::getParent).orElse(null);
            found = exe == null ? null : findGitDir(exe);
        }
        return found;
    }

    /** The git directory of the checkout holding {@code start}, following a worktree's {@code .git} pointer file. */
    @Nullable
    static Path findGitDir(Path start) {
        try {
            for (var dir = start.toAbsolutePath(); dir != null; dir = dir.getParent()) {
                var git = dir.resolve(".git");
                if (Files.isDirectory(git)) {
                    return git;
                }
                if (Files.isRegularFile(git)) {
                    var pointer = Files.readString(git).trim(); // "gitdir: <path>"
                    var target = Path.of(pointer.startsWith("gitdir:") ? pointer.substring("gitdir:".length()).trim() : pointer);
                    return dir.resolve(target).normalize();
                }
            }
        } catch (Exception e) { // NOSONAR - best-effort dev convenience, never fatal
            log.debug("Could not locate git dir for build label", e);
        }
        return null;
    }

    /** Current git branch (or short sha when detached); null outside a checkout. Best-effort. */
    @Nullable
    private static String detectLocalBranch() {
        var gitDir = gitDir();
        if (gitDir == null) {
            return null;
        }
        try {
            var head = Files.readString(gitDir.resolve("HEAD")).trim();
            if (head.startsWith("ref:")) {
                var ref = head.substring(4).trim(); // refs/heads/<branch> — keep slashes in the branch name
                return ref.startsWith("refs/heads/") ? ref.substring("refs/heads/".length()) : ref;
            }
            return shortSha(head); // detached HEAD → short sha
        } catch (Exception e) { // NOSONAR - best-effort dev convenience, never fatal
            log.debug("Could not determine git branch for build label", e);
            return null;
        }
    }

    /**
     * Short HEAD commit. Resolved from the per-worktree reflog ({@code logs/HEAD}), whose last entry's
     * new-oid is the current commit — this is correct for linked worktrees, where {@code refs/heads/*}
     * live in the shared common dir and may be packed. Null outside a checkout. Best-effort.
     */
    @Nullable
    private static String detectLocalCommit() {
        var gitDir = gitDir();
        if (gitDir == null) {
            return null;
        }
        try {
            var head = Files.readString(gitDir.resolve("HEAD")).trim();
            if (!head.startsWith("ref:")) {
                return shortSha(head); // detached HEAD is already the commit
            }
            var log = gitDir.resolve("logs/HEAD");
            if (Files.exists(log)) {
                var lines = Files.readAllLines(log);
                for (var i = lines.size() - 1; i >= 0; i--) {
                    var parts = lines.get(i).split("\\s+");
                    if (parts.length >= 2 && parts[1].length() >= 7) {
                        return shortSha(parts[1]); // "<old> <new> <author> ..." → new-oid
                    }
                }
            }
            return null;
        } catch (Exception e) { // NOSONAR - best-effort dev convenience, never fatal
            log.debug("Could not determine git commit for build label", e);
            return null;
        }
    }

    @Nullable
    private static String shortSha(String sha) {
        return sha.length() >= 7 ? sha.substring(0, 7) : sha.isBlank() ? null : sha;
    }
}
