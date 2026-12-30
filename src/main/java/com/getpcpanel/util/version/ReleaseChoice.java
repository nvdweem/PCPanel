package com.getpcpanel.util.version;

import static com.getpcpanel.util.version.Version.SNAPSHOT_POSTFIX;

import java.io.IOException;
import java.util.Comparator;

import com.getpcpanel.util.version.AutoUpdateService.UpdateException;
import com.getpcpanel.util.version.Version.SemVer;

import one.util.streamex.StreamEx;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** The release an update installs, picked from GitHub's list of releases: {@code json} is {@code release} as GitHub describes it. */
record ReleaseChoice(Version release, JsonNode json) {
    /**
     * Asks GitHub for the releases and picks one with {@link #chooseTarget}, or throws when none will do.
     *
     * @param version {@code pcpanel.version} of the running build, and {@code build} its {@code pcpanel.build}
     */
    static ReleaseChoice ask(ObjectMapper mapper, ReleaseAssets.Api api, boolean latest, boolean includePrereleases, String version, int build)
            throws IOException, InterruptedException {
        var root = mapper.readTree(api.get("?per_page=" + UpdateSource.RELEASES_PAGE));
        var releases = mapper.treeToValue(root, Version[].class);
        var snapshot = version.endsWith(SNAPSHOT_POSTFIX);
        var target = chooseTarget(releases, latest, includePrereleases, snapshot, SemVer.running(version, build), build);
        if (target == null) {
            throw new UpdateException(latest
                    ? "No suitable release was found to update to."
                    : "Could not find a release matching the running version (" + (snapshot ? version + " (" + build + ")" : version) + ") to reinstall.");
        }
        return new ReleaseChoice(target, StreamEx.of(root.valueStream()).findFirst(node -> node.path("id").asInt(0) == target.id()).orElseThrow());
    }

    /**
     * Pick the release to install.
     * <ul>
     *   <li>{@code latest} — update to the newest available, filtered by {@code includePrereleases} (the
     *       user's "check for pre-release versions" choice).</li>
     *   <li>otherwise — reinstall the current version. A release build matches its exact named release. A
     *       {@code currentIsSnapshot} build takes the pre-release that holds exactly this build, a branch's own
     *       included; when none does any more (the rolling tags only keep the newest build) it takes the newest
     *       build of the update channels.</li>
     * </ul>
     */
    static Version chooseTarget(Version[] releases, boolean latest, boolean includePrereleases, boolean currentIsSnapshot, SemVer currentSemVer, int build) {
        if (latest) {
            return selectLatest(releases, includePrereleases);
        }
        if (currentIsSnapshot) {
            var same = selectCurrent(releases, currentSemVer, true, build);
            return same != null ? same : selectLatest(releases, true);
        }
        return selectCurrent(StreamEx.of(releases).filter(Version::onUpdateChannel).toArray(Version[]::new), currentSemVer, false, build);
    }

    /** Newest release of the update channels, optionally including pre-releases (snapshots) rather than stable-only. */
    static Version selectLatest(Version[] releases, boolean includePrereleases) {
        return StreamEx.of(releases)
                       .filter(Version::onUpdateChannel)
                       .sorted(Comparator.comparing(Version::semVer).reversed())
                       .filter(v -> includePrereleases || !v.prerelease())
                       .findFirst()
                       .orElse(null);
    }

    /** The release matching the running version (same semver, and same build number for a snapshot). */
    static Version selectCurrent(Version[] releases, SemVer currentSemVer, boolean snapshot, int build) {
        return StreamEx.of(releases)
                       .filter(v -> v.semVer().compareTo(currentSemVer) == 0 && (!snapshot || v.getBuild() == build))
                       .findFirst()
                       .orElse(null);
    }
}
