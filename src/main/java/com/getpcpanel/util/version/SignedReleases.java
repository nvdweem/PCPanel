package com.getpcpanel.util.version;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.DigestOutputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Set;
import java.util.regex.Pattern;

import javax.annotation.Nullable;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.getpcpanel.util.SharedHttpClient;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import lombok.extern.log4j.Log4j2;

/**
 * The GitHub releases of {@link UpdateSource#GITHUB_REPO} as the self-updaters see them: every release is trusted only
 * through its signed {@link UpdateSignatures#ASSET_NAME}, and every file an updater installs is checked against the
 * SHA-256 that manifest lists for it. Shared by every {@link PlatformUpdater}.
 */
@Log4j2
@ApplicationScoped
public class SignedReleases {
    private static final String API = "https://api.github.com/repos/" + UpdateSource.GITHUB_REPO;
    /** A manifest is a few kilobytes; anything far larger is not one. */
    private static final long MAX_MANIFEST_BYTES = 1 << 20;

    @Inject ObjectMapper objectMapper;

    /** The keys this build trusts; a field so tests can sign with keys of their own. */
    Set<String> pinnedKeys = UpdateSource.UPDATE_KEYS;
    Set<String> revokedKeys = UpdateSource.REVOKED_UPDATE_KEYS;

    /** The newest releases, as GitHub lists them. */
    public JsonNode releases() throws IOException, InterruptedException {
        return getJson(API + "/releases?per_page=20", "the releases");
    }

    /** The release GitHub marks as Latest: the highest stable version. */
    public JsonNode latestRelease() throws IOException, InterruptedException {
        return getJson(API + "/releases/latest", "the latest release");
    }

    /** The release with the given tag, such as the rolling {@code latest-snapshot}. */
    public JsonNode release(String tag) throws IOException, InterruptedException {
        return getJson(API + "/releases/tags/" + URLEncoder.encode(tag, StandardCharsets.UTF_8), "release " + tag);
    }

    /** The first asset of {@code release} whose name matches, or null. */
    public static @Nullable JsonNode asset(JsonNode release, Pattern name) {
        for (var asset : release.path("assets")) {
            if (name.matcher(asset.path("name").asText("")).matches()) {
                return asset;
            }
        }
        return null;
    }

    /** The release's signed manifest, verified against this build's keys and tied to that release. */
    public UpdateManifest manifest(JsonNode release) throws IOException, InterruptedException {
        var tag = release.path("tag_name").asText("");
        var asset = asset(release, Pattern.compile(Pattern.quote(UpdateSignatures.ASSET_NAME)));
        if (asset == null) {
            throw new AutoUpdateService.UpdateException("Release " + tag + " is not signed for automatic updates. "
                    + "Please download the update from the release page instead.");
        }
        if (asset.path("size").asLong(0) > MAX_MANIFEST_BYTES) {
            throw new AutoUpdateService.UpdateException("The update manifest of release " + tag + " is too large.");
        }
        var envelope = getBytes(asset.path("browser_download_url").asText(""), MAX_MANIFEST_BYTES);
        try {
            var manifest = UpdateManifest.parse(objectMapper, UpdateSignatures.verify(objectMapper, envelope, pinnedKeys, revokedKeys));
            manifest.requireRelease(tag);
            return manifest;
        } catch (UpdateSignatures.UntrustedUpdateException e) {
            log.error("Release {} failed its signature check: {}", tag, e.getMessage());
            throw new AutoUpdateService.UpdateException(e.getMessage() + " The update was cancelled; please download it from the release page instead.");
        }
    }

    /**
     * Refuse {@code file} unless the manifest lists exactly its content under {@code assetName}. Call this before the
     * file is run, mounted or moved into place.
     */
    public static void requireFile(UpdateManifest manifest, String assetName, Path file) throws IOException {
        var expected = manifest.sha256(assetName);
        if (expected == null) {
            throw new AutoUpdateService.UpdateException("The signed manifest of release " + manifest.tag() + " does not list " + assetName
                    + "; the update was cancelled.");
        }
        var actual = sha256(file);
        if (!expected.equals(actual)) {
            log.error("{} has SHA-256 {}, but release {} signed {}", file, actual, manifest.tag(), expected);
            throw new AutoUpdateService.UpdateException("The downloaded " + assetName + " is not the file release " + manifest.tag()
                    + " published, so it was not installed. Please download the update from the release page instead.");
        }
    }

    /** Download {@code url} into a new private temporary directory as {@code fileName}. */
    public Path download(String url, String fileName) throws IOException, InterruptedException {
        var dir = Files.createTempDirectory("pcpanel-update-");
        var target = dir.resolve(fileName);
        var response = redirectingClient().send(HttpRequest.newBuilder(URI.create(url)).build(), HttpResponse.BodyHandlers.ofInputStream());
        try (var in = response.body()) {
            if (response.statusCode() / 100 != 2) {
                throw new AutoUpdateService.UpdateException("Downloading " + fileName + " failed with HTTP " + response.statusCode() + ".");
            }
            Files.copy(in, target, StandardCopyOption.REPLACE_EXISTING);
        }
        return target;
    }

    public static String sha256(Path file) throws IOException {
        try (var in = Files.newInputStream(file)) {
            return sha256(in);
        }
    }

    static String sha256(InputStream in) throws IOException {
        try {
            var digest = MessageDigest.getInstance("SHA-256");
            in.transferTo(new DigestOutputStream(OutputStream.nullOutputStream(), digest));
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is unavailable", e);
        }
    }

    /** Remove a downloaded file and the temporary directory {@link #download} made for it. */
    public static void deleteDownload(@Nullable Path file) {
        if (file == null) {
            return;
        }
        try {
            Files.deleteIfExists(file);
            Files.deleteIfExists(file.getParent());
        } catch (IOException e) {
            log.debug("Could not remove {}: {}", file, e.toString());
        }
    }

    private JsonNode getJson(String url, String what) throws IOException, InterruptedException {
        var request = HttpRequest.newBuilder(URI.create(url)).header("Accept", "application/vnd.github+json").build();
        var response = SharedHttpClient.get().send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() / 100 != 2) {
            throw new AutoUpdateService.UpdateException("GitHub returned HTTP " + response.statusCode() + " for " + what + ".");
        }
        return objectMapper.readTree(response.body());
    }

    private static byte[] getBytes(String url, long max) throws IOException, InterruptedException {
        var response = redirectingClient().send(HttpRequest.newBuilder(URI.create(url)).build(), HttpResponse.BodyHandlers.ofInputStream());
        try (var in = response.body()) {
            if (response.statusCode() / 100 != 2) {
                throw new AutoUpdateService.UpdateException("Downloading the update manifest failed with HTTP " + response.statusCode() + ".");
            }
            var bytes = in.readNBytes((int) max + 1);
            if (bytes.length > max) {
                throw new AutoUpdateService.UpdateException("The update manifest is too large.");
            }
            return bytes;
        }
    }

    /**
     * GitHub asset URLs redirect to a CDN, so downloads follow redirects (the shared client does not). Built per call
     * rather than held in a static field, to keep it out of the native-image build heap.
     */
    private static HttpClient redirectingClient() {
        return HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NORMAL).build();
    }
}
