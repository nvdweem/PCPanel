package com.getpcpanel.util.version;

import static com.getpcpanel.util.version.Version.SNAPSHOT_POSTFIX;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.Signature;
import java.security.spec.X509EncodedKeySpec;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.regex.Pattern;

import javax.annotation.Nullable;

import org.apache.commons.lang3.math.NumberUtils;

import com.getpcpanel.util.version.AutoUpdateService.UpdateException;
import com.getpcpanel.util.version.Version.SemVer;

import lombok.extern.log4j.Log4j2;
import one.util.streamex.StreamEx;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/**
 * What CI signed about a release's Windows installer and AppImages ({@code packaging/sign-update-manifest.sh}), kept in its release notes. One is only made by
 * {@link #read}, which checks the signature before it looks at the contents, so holding a manifest means it is ours.
 *
 * @param version the build's version: {@code 3.0} for a release, {@code 3.0.<build>} for a development build
 * @param tags    the release tags the build was published under
 */
@Log4j2
record UpdateManifest(String version, List<String> tags, List<SignedFile> files) {
    /** The comment {@code packaging/update-notes.py} puts in the release notes: the manifest and its signature, both base64. */
    private static final Pattern IN_NOTES = Pattern.compile("<!-- pcpanel-update-manifest ([A-Za-z0-9+/=]++) ([A-Za-z0-9+/=]++) -->");

    /**
     * One file, with its SHA-256 in hex. {@code tag} is the one release that has it, or null when all of {@link #tags} do:
     * a stable release and the snapshot channel it feeds each carry an AppImage of their own, under the same name.
     */
    record SignedFile(String name, String sha256, long size, @Nullable String tag) {
    }

    /** The signed manifest in a release's {@code notes}, or null when they hold none. */
    static @Nullable UpdateManifest inNotes(String notes, List<String> trustedKeys) {
        var matcher = IN_NOTES.matcher(notes);
        if (!matcher.find()) {
            return null;
        }
        byte[] json;
        try {
            json = Base64.getDecoder().decode(matcher.group(1));
        } catch (IllegalArgumentException e) {
            throw new UpdateException("The update's description could not be read, so it was not installed.");
        }
        return read(json, matcher.group(2).getBytes(StandardCharsets.US_ASCII), trustedKeys);
    }

    /** The manifest in {@code json}, when {@code signature} (base64) over exactly these bytes is by one of {@code trustedKeys}. */
    static UpdateManifest read(byte[] json, byte[] signature, List<String> trustedKeys) {
        if (!isSigned(json, signature, trustedKeys)) {
            throw new UpdateException("The update is not signed by PCPanel, so it was not installed.");
        }
        try {
            var root = JsonMapper.builderWithJackson2Defaults().build().readTree(json);
            var tags = new ArrayList<String>();
            root.path("tags").forEach(tag -> tags.add(tag.asString("")));
            var files = new ArrayList<SignedFile>();
            root.path("files").forEach(file -> files.add(new SignedFile(file.path("name").asString(""),
                    file.path("sha256").asString(""), file.path("size").asLong(-1), file.path("tag").asString(null))));
            return new UpdateManifest(root.path("version").asString(""), List.copyOf(tags), List.copyOf(files));
        } catch (JacksonException e) {
            log.warn("The signed update manifest is not readable", e);
            throw new UpdateException("The update's description could not be read, so it was not installed.");
        }
    }

    private static boolean isSigned(byte[] json, byte[] signature, List<String> trustedKeys) {
        byte[] raw;
        try {
            raw = Base64.getDecoder().decode(new String(signature, StandardCharsets.US_ASCII).trim());
        } catch (IllegalArgumentException e) {
            return false;
        }
        return StreamEx.of(trustedKeys).anyMatch(key -> isSignedBy(json, raw, key));
    }

    private static boolean isSignedBy(byte[] json, byte[] signature, String key) {
        try {
            var verifier = Signature.getInstance("Ed25519");
            verifier.initVerify(KeyFactory.getInstance("Ed25519").generatePublic(new X509EncodedKeySpec(Base64.getDecoder().decode(key))));
            verifier.update(json);
            return verifier.verify(signature);
        } catch (GeneralSecurityException e) {
            log.warn("The update's signature could not be checked: {}", e.toString()); // also a signature of the wrong length
            return false;
        }
    }

    /**
     * Checks that this manifest belongs to {@code release}: a signed pair of manifest and file stays valid forever, so
     * the tag and the version keep it from being passed off as another release. An update names the {@code running}
     * version, which it may not go below; reinstalling names none, since the newest build of a channel can be older.
     */
    void requireFor(Version release, @Nullable SemVer running) {
        if (!tags.contains(release.tag_name()) || semVer().compareTo(release.semVer()) != 0) {
            log.warn("Release {} ({}) carries the manifest of {} for {}", release.tag_name(), release.name(), version, tags);
            throw new UpdateException("The update belongs to another release than the one it was offered as, so it was not installed.");
        }
        if (running != null && semVer().compareTo(running) < 0) {
            throw new UpdateException("The update is older than the PCPanel you have, so it was not installed.");
        }
    }

    /** The file called {@code name} on the release tagged {@code tag}. */
    SignedFile file(String name, String tag) {
        return StreamEx.of(files).findFirst(file -> file.name().equals(name) && (file.tag() == null || file.tag().equals(tag)))
                       .orElseThrow(() -> new UpdateException("The downloaded file is not part of the signed update, so it was not installed."));
    }

    /** CI puts a release's version in its tag, and the build number behind a development build's version. */
    SemVer semVer() {
        var dot = version.lastIndexOf('.');
        if (dot < 0 || tags.contains("v" + version)) {
            return SemVer.fromName(version);
        }
        return new SemVer(SemVer.fromName(version.substring(0, dot)).parts(), SNAPSHOT_POSTFIX, NumberUtils.toInt(version.substring(dot + 1), -1));
    }
}
