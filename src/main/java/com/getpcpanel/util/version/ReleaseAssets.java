package com.getpcpanel.util.version;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.ZoneId;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Predicate;

import javax.annotation.Nullable;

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
    /** A manifest is a few hundred bytes. */
    static final int MAX_MANIFEST_BYTES = 64 * 1024;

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
     * The manifest of {@code release}, once its signature is by one of {@code trustedKeys} and it proves to be about this
     * release and no step back from {@code running} (null to reinstall). The addresses are null when the release has no such file.
     */
    static UpdateManifest manifest(Version release, @Nullable String manifestUrl, @Nullable String signatureUrl, List<String> trustedKeys, @Nullable SemVer running, Assets assets)
            throws IOException, InterruptedException {
        if (manifestUrl == null || signatureUrl == null) {
            throw new UpdateException("Release " + release.versionDisplay() + " is not signed for automatic updates. You can download it from the release page.");
        }
        var manifest = UpdateManifest.read(readSmall(manifestUrl, assets), readSmall(signatureUrl, assets), trustedKeys);
        manifest.requireFor(release, running);
        return manifest;
    }

    private static byte[] readSmall(String url, Assets assets) throws IOException, InterruptedException {
        try (var in = assets.open(URI.create(url))) {
            var bytes = in.readNBytes(MAX_MANIFEST_BYTES + 1);
            if (bytes.length > MAX_MANIFEST_BYTES) {
                throw new UpdateException("The update's description is too large, so it was not installed.");
            }
            return bytes;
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
