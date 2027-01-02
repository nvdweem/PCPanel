package com.getpcpanel.util.version;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.ZoneId;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Predicate;

import javax.annotation.Nullable;

import org.apache.commons.io.FileUtils;
import org.apache.commons.io.IOUtils;

import com.getpcpanel.util.SharedHttpClient;
import com.getpcpanel.util.version.AutoUpdateService.UpdateException;
import com.getpcpanel.util.version.Version.SemVer;

import tools.jackson.databind.JsonNode;

/** Reads the releases of {@link UpdateSource#GITHUB_REPO} and their files, for the updaters that check a signed {@link UpdateManifest}. */
final class ReleaseAssets {
    /** Where a release asset's address points, and where GitHub sends its download on to. */
    static final Set<String> ASSET_HOSTS = Set.of("github.com");
    static final Set<String> DOWNLOAD_HOSTS = Set.of("github.com", "objects.githubusercontent.com", "release-assets.githubusercontent.com");
    private static final int MAX_REDIRECTS = 5;

    /** Asks GitHub's API for {@code path} under the repository's {@code /releases} and gives its JSON, or throws when it can't be had. */
    @FunctionalInterface
    interface Api {
        String get(String path) throws IOException, InterruptedException;
    }

    /** Opens a release's file for reading, or throws when it can't be had. */
    @FunctionalInterface
    interface Assets {
        InputStream open(URI url) throws IOException, InterruptedException;
    }

    private ReleaseAssets() {
    }

    static String api(String path) throws IOException, InterruptedException {
        var url = "https://api.github.com/repos/" + UpdateSource.GITHUB_REPO + "/releases" + path;
        var request = HttpRequest.newBuilder(URI.create(url)).header("Accept", "application/vnd.github+json").build();
        var response = SharedHttpClient.get().send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() / 100 != 2) {
            var headers = response.headers();
            var refusal = VersionChecker.refusal(response.statusCode(), headers.firstValue("x-ratelimit-remaining").orElse(null),
                    headers.firstValue("x-ratelimit-reset").orElse(null), ZoneId.systemDefault());
            throw new UpdateException(refusal != null ? refusal : "GitHub returned HTTP " + response.statusCode() + " while looking for the update.");
        }
        return response.body();
    }

    /** The {@code browser_download_url} of the first asset of {@code release} with a matching name, or null. */
    static @Nullable String find(JsonNode release, Predicate<String> wanted) {
        for (var asset : release.path("assets")) {
            if (wanted.test(asset.path("name").asString(""))) {
                return asset.path("browser_download_url").asString(null);
            }
        }
        return null;
    }

    /**
     * The manifest in the {@code notes} of {@code release}, once its signature is by one of {@code trustedKeys} and it proves to
     * be about this release and no step back from {@code running} (null to reinstall).
     */
    static UpdateManifest manifest(Version release, String notes, List<String> trustedKeys, @Nullable SemVer running) {
        var manifest = UpdateManifest.inNotes(notes, trustedKeys);
        if (manifest == null) {
            throw new UpdateException("Release " + release.versionDisplay() + " is not signed for automatic updates. You can download it from the release page.");
        }
        manifest.requireFor(release, running);
        return manifest;
    }

    /** The release notes of {@code release}, empty when it has none. */
    static String notes(JsonNode release) {
        return release.path("body").asString("");
    }

    /**
     * Downloads the file at {@code url} to {@code path} and returns it open, once it is proven to be the one of that name CI
     * signed for {@code release}. The manifest in {@code notes} comes first, so an update that would be refused anyway is not
     * downloaded. Without {@code trustedKeys} the file is taken as it comes. Leaves nothing behind when it throws.
     */
    static UpdateFile fetch(Version release, String notes, URI url, Path path, List<String> trustedKeys, @Nullable SemVer running, Assets assets)
            throws IOException, InterruptedException {
        var expected = trustedKeys.isEmpty() ? null : manifest(release, notes, trustedKeys, running).file(path.getFileName().toString());
        UpdateFile file = null;
        try {
            try (var in = assets.open(url); var out = Files.newOutputStream(path)) {
                // One byte more than expected is enough to see that it is another file.
                IOUtils.copyLarge(in, out, 0, expected == null ? Long.MAX_VALUE : expected.size() + 1);
            }
            file = UpdateFile.open(path);
            if (expected != null) {
                file.require(expected);
            }
            return file;
        } catch (IOException | InterruptedException | RuntimeException e) {
            IOUtils.closeQuietly(file);
            FileUtils.deleteQuietly(path.toFile());
            throw e;
        }
    }

    /** The contents of a release's asset. */
    static InputStream open(URI url) throws IOException, InterruptedException {
        var response = openDownload(url);
        if (response.statusCode() / 100 != 2) {
            response.body().close();
            throw new UpdateException("Downloading the update failed with HTTP " + response.statusCode() + ".");
        }
        return response.body();
    }

    /**
     * Requests the asset, following GitHub's redirect to its CDN by hand so that every address on the way is checked
     * before it is asked. The client is built here rather than as a static field to keep it out of the native-image
     * build heap; the shared one is not used since it has settings of its own.
     */
    private static HttpResponse<InputStream> openDownload(URI url) throws IOException, InterruptedException {
        var client = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).build();
        var next = checkDownload(url, ASSET_HOSTS);
        for (var redirects = 0; redirects <= MAX_REDIRECTS; redirects++) {
            var response = client.send(HttpRequest.newBuilder(next).build(), HttpResponse.BodyHandlers.ofInputStream());
            var location = response.headers().firstValue("location").orElse(null);
            if (response.statusCode() / 100 != 3 || location == null) {
                return response;
            }
            response.body().close();
            next = checkDownload(next.resolve(location), DOWNLOAD_HOSTS);
        }
        throw new UpdateException("Downloading the update was redirected too often.");
    }

    /** {@code url} when it is HTTPS on one of {@code hosts}; an update is run, so it comes from nowhere else. */
    static URI checkDownload(URI url, Set<String> hosts) {
        if (!"https".equalsIgnoreCase(url.getScheme()) || url.getHost() == null || !hosts.contains(url.getHost().toLowerCase(Locale.ROOT))
                || url.getRawUserInfo() != null || url.getPort() != -1 && url.getPort() != 443) {
            throw new UpdateException("The update would come from " + url.getScheme() + "://" + url.getHost() + ", which is not GitHub, so it was not downloaded.");
        }
        return url;
    }
}
