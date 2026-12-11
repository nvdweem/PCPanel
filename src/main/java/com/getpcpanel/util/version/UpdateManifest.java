package com.getpcpanel.util.version;

import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

import javax.annotation.Nullable;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * What a release vouches for, signed by CI ({@code packaging/update-manifest.sh}) and verified by
 * {@link UpdateSignatures}:
 *
 * <pre>{
 *   "format": 1,
 *   "repository": "nvdweem/PCPanel",
 *   "tag": "v2.6.1",
 *   "version": "2.6.1",
 *   "files": { "PCPanel-2.6.1-setup.exe": "&lt;sha256 hex&gt;", ... },
 *   "flatpak": { "stable": "&lt;OSTree commit&gt;", "snapshot": "&lt;OSTree commit&gt;" }
 * }</pre>
 *
 * The repository and tag tie a manifest to the release it is attached to, so a signed manifest of one release cannot
 * be attached to another. {@code flatpak} maps a branch of the hosted OSTree repository to the commit this release
 * published on it; it is absent when the build published none.
 */
record UpdateManifest(String repository, String tag, String version, Map<String, String> files, Map<String, String> flatpak) {
    static final int FORMAT = 1;

    static UpdateManifest parse(ObjectMapper mapper, byte[] payload) throws UpdateSignatures.UntrustedUpdateException {
        JsonNode root;
        try {
            root = mapper.readTree(payload);
        } catch (Exception e) {
            throw new UpdateSignatures.UntrustedUpdateException("The signed update manifest is not valid JSON.");
        }
        if (root.path("format").asInt(-1) != FORMAT) {
            throw new UpdateSignatures.UntrustedUpdateException("The update manifest has an unknown format.");
        }
        return new UpdateManifest(root.path("repository").asText(""), root.path("tag").asText(""), root.path("version").asText(""),
                strings(root.path("files")), strings(root.path("flatpak")));
    }

    /** The manifest must describe {@code tag} of {@link UpdateSource#GITHUB_REPO}, the release it was downloaded from. */
    void requireRelease(String tag) throws UpdateSignatures.UntrustedUpdateException {
        if (!UpdateSource.GITHUB_REPO.equalsIgnoreCase(repository) || !tag.equals(this.tag)) {
            throw new UpdateSignatures.UntrustedUpdateException(
                    "The update manifest belongs to " + repository + " " + this.tag + ", not to " + UpdateSource.GITHUB_REPO + " " + tag + ".");
        }
    }

    /** The SHA-256 the release published for the named file, or null when it lists none. */
    @Nullable String sha256(String fileName) {
        var value = files.get(fileName);
        return value == null ? null : value.toLowerCase(Locale.ROOT);
    }

    private static Map<String, String> strings(JsonNode node) {
        var result = new TreeMap<String, String>();
        node.properties().forEach(e -> {
            if (e.getValue().isTextual()) {
                result.put(e.getKey(), e.getValue().asText());
            }
        });
        return Map.copyOf(result);
    }
}
