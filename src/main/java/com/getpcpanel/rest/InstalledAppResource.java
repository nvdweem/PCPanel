package com.getpcpanel.rest;

import java.io.File;
import java.time.Duration;
import java.util.List;

import javax.annotation.Nullable;

import org.apache.commons.io.FilenameUtils;

import com.getpcpanel.iconextract.IIconService;
import com.getpcpanel.integration.program.apps.InstalledApp;
import com.getpcpanel.integration.program.apps.InstalledAppScanner;
import com.getpcpanel.integration.program.apps.InstalledApps;
import com.getpcpanel.platform.process.RunningApps;
import com.getpcpanel.platform.process.WebApps;
import com.getpcpanel.rest.model.dto.InstalledAppDto;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import lombok.extern.log4j.Log4j2;

/** The installed apps, for the "Open app" action's picker. */
@Log4j2
@Path("/api/apps")
@ApplicationScoped
@Produces(MediaType.APPLICATION_JSON)
public class InstalledAppResource {
    /** The list is a walk over the file system plus an icon per app, so an editor opened again soon reuses it. */
    private static final Duration CACHE_FOR = Duration.ofMinutes(1);
    private static final long FIRST_MS = 2_000;

    private final InstalledAppScanner scanner;
    private final IIconService iconService;
    private final RunningApps running;
    @Nullable private List<InstalledAppDto> cached;
    private long cachedAt;

    @Inject
    public InstalledAppResource(InstalledAppScanner scanner, IIconService iconService, RunningApps running) {
        this.scanner = scanner;
        this.iconService = iconService;
        this.running = running;
    }

    @GET
    @Path("installed")
    public synchronized List<InstalledAppDto> listInstalled() {
        var now = System.nanoTime();
        if (cached == null || now - cachedAt > CACHE_FOR.toNanos()) {
            cached = InstalledApps.tidy(scanner.scan()).stream().map(this::toDto).toList();
            cachedAt = now;
        }
        return cached;
    }

    /** Which of these programs run now. */
    @POST
    @Path("running")
    @Consumes(MediaType.APPLICATION_JSON)
    public List<String> running(@Nullable List<String> programs) {
        running.names();
        running.awaitFirst(FIRST_MS);
        return programs == null ? List.of() : programs.stream().filter(running::isRunning).toList();
    }

    private InstalledAppDto toDto(InstalledApp app) {
        return new InstalledAppDto(app.name(), app.target(), app.exe(), FilenameUtils.getName(app.program()), icon(app), WebApps.isWebApp(app.program()));
    }

    /** Like the running-app list, one app whose icon cannot be read gets none rather than failing the list. */
    @Nullable
    private String icon(InstalledApp app) {
        try {
            return ProcessResource.encodeIcon(iconService.getIconForFile(32, 32, new File(app.iconFile())));
        } catch (Throwable t) {
            log.debug("Failed to extract icon for {}", app.iconFile(), t);
            return null;
        }
    }
}
