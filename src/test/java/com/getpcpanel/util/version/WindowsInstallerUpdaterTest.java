package com.getpcpanel.util.version;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.URI;

import org.junit.jupiter.api.Test;

import com.getpcpanel.util.version.Version.SemVer;

class WindowsInstallerUpdaterTest {
    /** A release as CI tags it: a stable one by its version, a pre-release as the development line's. */
    private static Version release(int id, String name, boolean prerelease) {
        return release(id, prerelease ? "latest-snapshot" : "v" + name.replaceFirst("^v", ""), name, prerelease);
    }

    private static Version release(int id, String tag, String name, boolean prerelease) {
        return new Version(id, tag, "https://example/" + id, name, prerelease);
    }

    @Test
    void setupAssetPatternMatchesTheCiArtifactOnly() {
        assertTrue(WindowsInstallerUpdater.SETUP_ASSET.matcher("PCPanel-1.8.123-setup.exe").matches());
        assertTrue(WindowsInstallerUpdater.SETUP_ASSET.matcher("pcpanel-2.0-setup.exe").matches());
        assertTrue(WindowsInstallerUpdater.SETUP_ASSET.matcher("PCPanel-2.0.71-setup.exe").matches()); // real snapshot asset name
        // Not the installer: the Linux artifacts, or a checksum file.
        assertFalse(WindowsInstallerUpdater.SETUP_ASSET.matcher("PCPanel-1.8.123.AppImage").matches());
        assertFalse(WindowsInstallerUpdater.SETUP_ASSET.matcher("pcpanel_1.8.123_amd64.deb").matches());
        assertFalse(WindowsInstallerUpdater.SETUP_ASSET.matcher("PCPanel-setup.exe.sha256").matches());
    }

    // Real release shapes from the repo: the rolling snapshot channel is one pre-release whose name
    // carries the build number, e.g. "v2.0-SNAPSHOT Pre-Release (71)", tagged latest-snapshot.
    @Test
    void chooseTargetSnapshotAlwaysTakesNewestPreReleaseEvenWhenRunningANewerBuild() {
        var releases = new Version[] {
                release(2, "v2.0-SNAPSHOT Pre-Release (71)", true), // published rolling build
                release(1, "v1.7.1", false),
        };
        // Running build 73 (newer than the published 71): reinstall-current must still resolve, to 71,
        // instead of demanding a non-existent "build 73" release.
        var current = SemVer.fromName("2.0-SNAPSHOT").withBuild(73);
        assertEquals(2, WindowsInstallerUpdater.chooseTarget(releases, false, true, true, current, 73).id());
        assertEquals(2, WindowsInstallerUpdater.chooseTarget(releases, true, true, true, current, 73).id());
    }

    @Test
    void chooseTargetReleaseBuildReinstallsTheExactCurrentVersion() {
        var releases = new Version[] {
                release(3, "v2.1", false),
                release(2, "v2.0", false),
        };
        assertEquals(2, WindowsInstallerUpdater.chooseTarget(releases, false, false, false, SemVer.fromName("2.0"), -1).id());
        // ...but "update to latest" jumps to the newest stable.
        assertEquals(3, WindowsInstallerUpdater.chooseTarget(releases, true, false, false, SemVer.fromName("2.0"), -1).id());
    }

    @Test
    void chooseTargetPreReleaseOptInControlsWhetherUpdatesSeeSnapshots() {
        var releases = new Version[] {
                release(3, "v2.1-SNAPSHOT Pre-Release (10)", true),
                release(2, "v2.0", false),
        };
        // Opted in: update jumps to the newer pre-release.
        assertEquals(3, WindowsInstallerUpdater.chooseTarget(releases, true, true, false, SemVer.fromName("2.0"), -1).id());
        // Opted out: only stable is considered, so it stays on 2.0.
        assertEquals(2, WindowsInstallerUpdater.chooseTarget(releases, true, false, false, SemVer.fromName("2.0"), -1).id());
    }

    @Test
    void selectLatestStableSkipsPreReleasesForAReleaseBuild() {
        var releases = new Version[] {
                release(3, "2.1 (30)", true),   // newest, but a pre-release
                release(2, "2.0", false),
                release(1, "1.9", false),
        };
        assertEquals(2, WindowsInstallerUpdater.selectLatest(releases, false).id());
    }

    @Test
    void selectLatestIncludesPreReleasesForASnapshotBuild() {
        var releases = new Version[] {
                release(3, "2.1 (30)", true),
                release(2, "2.0", false),
        };
        assertEquals(3, WindowsInstallerUpdater.selectLatest(releases, true).id());
    }

    @Test
    void selectCurrentMatchesTheRunningReleaseVersion() {
        var releases = new Version[] {
                release(2, "2.0", false),
                release(1, "1.9", false),
        };
        assertEquals(1, WindowsInstallerUpdater.selectCurrent(releases, SemVer.fromName("1.9"), false, -1).id());
    }

    @Test
    void selectCurrentMatchesTheBuildNumberForASnapshot() {
        var releases = new Version[] {
                release(3, "2.0 (31)", true),
                release(2, "2.0 (30)", true),
        };
        assertEquals(2, WindowsInstallerUpdater.selectCurrent(releases, SemVer.fromName("2.0").withBuild(30), true, 30).id());
    }

    @Test
    void selectCurrentReturnsNullWhenNoReleaseMatches() {
        var releases = new Version[] { release(2, "2.0", false) };
        assertNull(WindowsInstallerUpdater.selectCurrent(releases, SemVer.fromName("1.5"), false, -1));
    }

    @Test
    void aBranchTestBuildIsNeverAnUpdate() {
        var releases = new Version[] {
                release(3, "latest-feature-x", "v9.0-SNAPSHOT Pre-Release (99)", true),
                release(2, "latest-snapshot", "v2.1-SNAPSHOT Pre-Release (10)", true),
                release(1, "v2.0", "v2.0", false),
        };
        assertEquals(2, WindowsInstallerUpdater.selectLatest(releases, true).id());
        assertEquals(1, WindowsInstallerUpdater.selectLatest(releases, false).id());
    }

    @Test
    void reinstallingABranchBuildTakesItsOwnReleaseWhileThatHoldsTheSameBuild() {
        var releases = new Version[] {
                release(3, "latest-feature-x", "v2.1-SNAPSHOT Pre-Release (12)", true),
                release(2, "latest-snapshot", "v2.1-SNAPSHOT Pre-Release (10)", true),
        };
        var snapshot = SemVer.fromName("2.1-SNAPSHOT");
        assertEquals(3, WindowsInstallerUpdater.chooseTarget(releases, false, false, true, snapshot.withBuild(12), 12).id());
        // the branch has published another build since: the development line's is what is left
        assertEquals(2, WindowsInstallerUpdater.chooseTarget(releases, false, false, true, snapshot.withBuild(11), 11).id());
    }

    @Test
    void theInstallerComesFromGitHubOverHttps() {
        var asset = URI.create("https://github.com/o/r/releases/download/v1/PCPanel-1-setup.exe");
        assertEquals(asset, WindowsInstallerUpdater.checkDownload(asset, WindowsInstallerUpdater.ASSET_HOSTS));
        var cdn = URI.create("https://release-assets.githubusercontent.com/x?sig=1");
        assertEquals(cdn, WindowsInstallerUpdater.checkDownload(cdn, WindowsInstallerUpdater.DOWNLOAD_HOSTS));
        assertThrows(AutoUpdateService.UpdateException.class, () -> WindowsInstallerUpdater.checkDownload(cdn, WindowsInstallerUpdater.ASSET_HOSTS));
        for (var url : new String[] { "http://github.com/a.exe", "https://github.com.evil.example/a.exe", "https://evil.example/a.exe",
                "https://github.com:8443/a.exe", "https://user@github.com/a.exe", "file:///a.exe" }) {
            assertThrows(AutoUpdateService.UpdateException.class,
                    () -> WindowsInstallerUpdater.checkDownload(URI.create(url), WindowsInstallerUpdater.DOWNLOAD_HOSTS), url);
        }
    }

    @Test
    void theInstallerNameStaysInsideItsFolder() {
        assertEquals("PCPanel-1-setup.exe", WindowsInstallerUpdater.installerName(URI.create("https://github.com/x/PCPanel-1-setup.exe")));
        assertEquals("PCPanel-setup.exe", WindowsInstallerUpdater.installerName(URI.create("https://github.com/x/")));
        for (var name : new String[] { "..%5C..%5Cevil.exe", "a%2F..%2Fevil.exe", "..", "%2e%2e%5cevil.exe" }) {
            assertThrows(AutoUpdateService.UpdateException.class,
                    () -> WindowsInstallerUpdater.installerName(URI.create("https://github.com/x/" + name)), name);
        }
    }
}
