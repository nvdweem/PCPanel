package com.getpcpanel.report;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import org.apache.commons.lang3.StringUtils;
import org.eclipse.microprofile.config.inject.ConfigProperty;

import com.getpcpanel.device.DeviceHolder;
import com.getpcpanel.device.provider.pcpanel.LightingTrace;
import com.getpcpanel.profile.SaveService;
import com.getpcpanel.report.dto.BugReportRequest;
import com.getpcpanel.report.dto.BugReportResponse;
import com.getpcpanel.report.dto.ClientRequestFailure;
import com.getpcpanel.rest.PlatformResource;
import com.getpcpanel.util.io.FileUtil;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import lombok.extern.log4j.Log4j2;
import one.util.streamex.StreamEx;
import tools.jackson.databind.ObjectMapper;

/**
 * Assembles the diagnostics bundle that a reporter attaches to their issue. It is written to
 * {@code <data dir>/reports} — beside {@code logs} and {@code profiles.json} — so it is findable again
 * later without repeating the report, and so "send me the bundle from Tuesday" is answerable.
 *
 * <p>Everything except the user's own words is optional and off unless the dialog asked for it. Only
 * the newest {@link #KEEP_REPORTS} bundles are retained, so the folder cannot grow without bound.
 */
@Log4j2
@ApplicationScoped
public class BugReportService {
    static final String REPORTS_DIR = "reports";
    static final int KEEP_REPORTS = 5;
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss");

    @Inject FileUtil fileUtil;
    @Inject SaveService saveService;
    @Inject ProfileRedactor redactor;
    @Inject SystemInfoCollector systemInfo;
    @Inject ThreadDumpCollector threadDump;
    @Inject BugReportUrlBuilder urlBuilder;
    @Inject PlatformResource platform;
    @Inject DeviceHolder devices;
    @Inject ObjectMapper mapper;
    @Inject LightingTrace lightingTrace;

    @ConfigProperty(name = "quarkus.log.file.path")
    String logFilePath;

    @ConfigProperty(name = "quarkus.http.access-log.log-directory")
    String accessLogDirectory;

    @ConfigProperty(name = "quarkus.http.access-log.base-file-name")
    String accessLogBaseName;

    @ConfigProperty(name = "quarkus.http.access-log.log-suffix", defaultValue = ".log")
    String accessLogSuffix;

    public BugReportResponse create(BugReportRequest request) throws IOException {
        var dir = fileUtil.getFile(REPORTS_DIR);
        Files.createDirectories(dir.toPath());

        var fileName = "pcpanel-report-" + LocalDateTime.now().format(STAMP) + ".zip";
        var target = new File(dir, fileName);

        var info = platform.get();
        var deviceLabel = deviceLabel(request.deviceSerial());
        var issueUrl = urlBuilder.build(request, info.version(), info.os(), deviceLabel, fileName);

        var serials = serialMask(request.deviceSerial());
        try (var out = new ZipOutputStream(Files.newOutputStream(target.toPath()), StandardCharsets.UTF_8)) {
            writeText(out, serials, "report.md", reportMarkdown(request, deviceLabel, info.version(), info.os()));
            if (request.includeSystemInfo()) {
                writeText(out, serials, "system.txt", systemInfo.collect());
                // Rides the same opt-in: it is a fact about the running application, and one that is only
                // ever collectable while the problem is still on screen. Its own toggle would be off in
                // precisely the reports that need it.
                writeText(out, serials, "threads.txt", threadDump.collect());
            }
            if (request.includeProfile()) {
                writeText(out, serials, "profiles.json", redactor.redactedJson(saveService.get()));
            }
            if (request.includeClientDiagnostics()) {
                writeText(out, serials, "browser.json", clientDiagnostics(request));
            }
            if (request.includeLog()) {
                for (var logFile : logFiles()) {
                    writeEntry(out, serials, "logs/" + logFile.getFileName(), Files.readAllBytes(logFile));
                }
            }
        }

        prune(dir);
        log.info("Wrote bug report bundle {}", target);
        return new BugReportResponse(fileName, target.getAbsolutePath(), issueUrl);
    }

    /**
     * The application log, the access log and the lighting trace, each with its most recent rotation when one exists.
     * The trace is empty unless the user switched it on.
     */
    private List<Path> logFiles() {
        var candidates = new ArrayList<Path>();
        for (var file : List.of(Path.of(logFilePath), Path.of(accessLogDirectory, accessLogBaseName + ".log"), Path.of(lightingTrace.file()))) {
            candidates.add(file);
            candidates.add(file.resolveSibling(file.getFileName() + ".1"));
        }
        return candidates.stream().filter(Files::isReadable).toList();
    }

    private String deviceLabel(String serial) {
        if (StringUtils.isBlank(serial)) {
            return "";
        }
        var masked = SerialMask.of(serial);
        return devices.getDevice(serial)
                      .map(d -> d.descriptor().displayName() + " (" + masked + ")")
                      .orElse(masked);
    }

    /** Every device this install knows of, saved or connected, plus the one the report is about. */
    private SerialMask serialMask(String reported) {
        var serials = new LinkedHashSet<>(saveService.get().getDevices().keySet());
        devices.all().forEach(device -> serials.add(device.getSerialNumber()));
        if (reported != null) {
            serials.add(reported);
        }
        return new SerialMask(serials);
    }

    private String reportMarkdown(BugReportRequest request, String deviceLabel, String version, String os) {
        return """
                # PCPanel bug report

                ## What went wrong

                %s

                ## Steps to reproduce

                %s

                ## What was expected

                %s

                ## Reported against

                - Version: %s
                - OS: %s
                - Device: %s
                """.formatted(
                blankAsUnanswered(request.summary()),
                blankAsUnanswered(request.steps()),
                blankAsUnanswered(request.expected()),
                version, os, StringUtils.defaultIfBlank(deviceLabel, "not device-specific"));
    }

    private String clientDiagnostics(BugReportRequest request) throws IOException {
        // Built as a tree rather than a wrapper record: the record would be one more type needing a
        // native-image reflection registration for no gain.
        var payload = mapper.createObjectNode();
        payload.set("console", mapper.valueToTree(request.consoleEntries() == null ? List.of() : request.consoleEntries()));
        var failed = StreamEx.of(request.failedRequests() == null ? List.of() : request.failedRequests()).map(BugReportService::withoutSecretQuery).toList();
        payload.set("failedRequests", mapper.valueToTree(failed));
        return mapper.writerWithDefaultPrettyPrinter().writeValueAsString(payload);
    }

    /** The browser's record of a request keeps its query, which for these paths holds what the access log leaves out too. */
    static ClientRequestFailure withoutSecretQuery(ClientRequestFailure failure) {
        var url = failure.url();
        if (url == null || !url.contains("/api/steps/now?")) {
            return failure;
        }
        return new ClientRequestFailure(failure.timestamp(), failure.method(), StringUtils.substringBefore(url, "?"), failure.status(), failure.statusText(), failure.responseSnippet());
    }

    private static String blankAsUnanswered(String value) {
        return StringUtils.defaultIfBlank(StringUtils.strip(value), "_(not answered)_");
    }

    private static void writeText(ZipOutputStream out, SerialMask serials, String name, String content) throws IOException {
        writeEntry(out, serials, name, content.getBytes(StandardCharsets.UTF_8));
    }

    private static void writeEntry(ZipOutputStream out, SerialMask serials, String name, byte[] content) throws IOException {
        out.putNextEntry(new ZipEntry(name));
        out.write(serials.apply(content));
        out.closeEntry();
    }

    /** Keeps the folder bounded: bundles are a diagnostic convenience, not history worth accumulating. */
    private static void prune(File dir) {
        try (var listing = Files.list(dir.toPath())) {
            listing.filter(p -> p.getFileName().toString().startsWith("pcpanel-report-"))
                   .sorted(Comparator.comparing((Path p) -> p.getFileName().toString()).reversed())
                   .skip(KEEP_REPORTS)
                   .forEach(BugReportService::delete);
        } catch (IOException e) {
            log.warn("Unable to prune the reports folder", e);
        }
    }

    private static void delete(Path path) {
        try {
            Files.delete(path);
        } catch (IOException e) {
            log.warn("Unable to delete old report {}", path, e);
        }
    }
}
