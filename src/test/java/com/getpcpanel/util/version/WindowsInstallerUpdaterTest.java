package com.getpcpanel.util.version;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.URI;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.getpcpanel.util.version.Version.SemVer;

class WindowsInstallerUpdaterTest {
    /** A release as CI tags it: a stable one by its version, a pre-release as the development line's. */
    private static Version release(int id, String name, boolean prerelease) {
        return release(id, prerelease ? "snapshot-3.0." + id : "v" + name.replaceFirst("^v", ""), name, prerelease);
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

    // Real release shapes from the repo: a development build is a pre-release whose name
    // carries the build number, e.g. "v2.0-SNAPSHOT Pre-Release (71)".
    @Test
    void chooseTargetSnapshotAlwaysTakesNewestPreReleaseEvenWhenRunningANewerBuild() {
        var releases = new Version[] {
                release(2, "v2.0-SNAPSHOT Pre-Release (71)", true), // newest published build
                release(1, "v1.7.1", false),
        };
        // Running build 73 (newer than the published 71): reinstall-current must still resolve, to 71,
        // instead of demanding a non-existent "build 73" release.
        var current = SemVer.fromName("2.0-SNAPSHOT").withBuild(73);
        assertEquals(2, ReleaseChoice.chooseTarget(releases, false, true, true, current, 73).id());
        assertEquals(2, ReleaseChoice.chooseTarget(releases, true, true, true, current, 73).id());
    }

    @Test
    void chooseTargetReleaseBuildReinstallsTheExactCurrentVersion() {
        var releases = new Version[] {
                release(3, "v2.1", false),
                release(2, "v2.0", false),
        };
        assertEquals(2, ReleaseChoice.chooseTarget(releases, false, false, false, SemVer.fromName("2.0"), -1).id());
        // ...but "update to latest" jumps to the newest stable.
        assertEquals(3, ReleaseChoice.chooseTarget(releases, true, false, false, SemVer.fromName("2.0"), -1).id());
    }

    @Test
    void chooseTargetPreReleaseOptInControlsWhetherUpdatesSeeSnapshots() {
        var releases = new Version[] {
                release(3, "v2.1-SNAPSHOT Pre-Release (10)", true),
                release(2, "v2.0", false),
        };
        // Opted in: update jumps to the newer pre-release.
        assertEquals(3, ReleaseChoice.chooseTarget(releases, true, true, false, SemVer.fromName("2.0"), -1).id());
        // Opted out: only stable is considered, so it stays on 2.0.
        assertEquals(2, ReleaseChoice.chooseTarget(releases, true, false, false, SemVer.fromName("2.0"), -1).id());
    }

    @Test
    void selectLatestStableSkipsPreReleasesForAReleaseBuild() {
        var releases = new Version[] {
                release(3, "2.1 (30)", true),   // newest, but a pre-release
                release(2, "2.0", false),
                release(1, "1.9", false),
        };
        assertEquals(2, ReleaseChoice.selectLatest(releases, false).id());
    }

    @Test
    void selectLatestIncludesPreReleasesForASnapshotBuild() {
        var releases = new Version[] {
                release(3, "2.1 (30)", true),
                release(2, "2.0", false),
        };
        assertEquals(3, ReleaseChoice.selectLatest(releases, true).id());
    }

    @Test
    void selectCurrentMatchesTheRunningReleaseVersion() {
        var releases = new Version[] {
                release(2, "2.0", false),
                release(1, "1.9", false),
        };
        assertEquals(1, ReleaseChoice.selectCurrent(releases, SemVer.fromName("1.9"), false, -1).id());
    }

    @Test
    void selectCurrentMatchesTheBuildNumberForASnapshot() {
        var releases = new Version[] {
                release(3, "2.0 (31)", true),
                release(2, "2.0 (30)", true),
        };
        assertEquals(2, ReleaseChoice.selectCurrent(releases, SemVer.fromName("2.0").withBuild(30), true, 30).id());
    }

    @Test
    void selectCurrentReturnsNullWhenNoReleaseMatches() {
        var releases = new Version[] { release(2, "2.0", false) };
        assertNull(ReleaseChoice.selectCurrent(releases, SemVer.fromName("1.5"), false, -1));
    }

    @Test
    void aBranchTestBuildIsNeverAnUpdate() {
        var releases = new Version[] {
                release(3, "test-feature-x-9.0.99", "v9.0-SNAPSHOT Pre-Release (99)", true),
                release(2, "snapshot-2.1.10", "v2.1-SNAPSHOT Pre-Release (10)", true),
                release(1, "v2.0", "v2.0", false),
        };
        assertEquals(2, ReleaseChoice.selectLatest(releases, true).id());
        assertEquals(1, ReleaseChoice.selectLatest(releases, false).id());
    }

    /** Where installs from before each build had its own tag move over; the build is also there under that tag. */
    @Test
    void theReleaseForOlderInstallsIsNoUpdate() {
        var releases = new Version[] {
                release(3, "latest-snapshot", "v2.1-SNAPSHOT Pre-Release (10)", true),
                release(2, "snapshot-2.1.10", "v2.1-SNAPSHOT Pre-Release (10)", true),
        };
        assertEquals(2, ReleaseChoice.selectLatest(releases, true).id());
    }

    @Test
    void aStableReleaseReachesThoseOnDevelopmentBuildsAndTheNextBuildAfterIt() {
        var stable = release(2, "v2.1", "v2.1", false);
        var releases = new Version[] { release(1, "snapshot-2.1.10", "v2.1-SNAPSHOT Pre-Release (10)", true), stable };
        assertEquals(2, ReleaseChoice.selectLatest(releases, true).id());
        assertEquals(3, ReleaseChoice.selectLatest(new Version[] { stable, release(3, "snapshot-2.2.11", "v2.2-SNAPSHOT Pre-Release (11)", true) }, true).id());
    }

    @Test
    void reinstallingABranchBuildTakesItsOwnReleaseWhileThatHoldsTheSameBuild() {
        var releases = new Version[] {
                release(3, "test-feature-x-9.0.99", "v2.1-SNAPSHOT Pre-Release (12)", true),
                release(2, "snapshot-2.1.10", "v2.1-SNAPSHOT Pre-Release (10)", true),
        };
        var snapshot = SemVer.fromName("2.1-SNAPSHOT");
        assertEquals(3, ReleaseChoice.chooseTarget(releases, false, false, true, snapshot.withBuild(12), 12).id());
        // the branch has published another build since: the development line's is what is left
        assertEquals(2, ReleaseChoice.chooseTarget(releases, false, false, true, snapshot.withBuild(11), 11).id());
    }

    @Test
    void theInstallerComesFromGitHubOverHttps() {
        var asset = URI.create("https://github.com/o/r/releases/download/v1/PCPanel-1-setup.exe");
        assertEquals(asset, ReleaseAssets.checkDownload(asset, ReleaseAssets.ASSET_HOSTS));
        var cdn = URI.create("https://release-assets.githubusercontent.com/x?sig=1");
        assertEquals(cdn, ReleaseAssets.checkDownload(cdn, ReleaseAssets.DOWNLOAD_HOSTS));
        assertThrows(AutoUpdateService.UpdateException.class, () -> ReleaseAssets.checkDownload(cdn, ReleaseAssets.ASSET_HOSTS));
        for (var url : new String[] { "http://github.com/a.exe", "https://github.com.evil.example/a.exe", "https://evil.example/a.exe",
                "https://github.com:8443/a.exe", "https://user@github.com/a.exe", "file:///a.exe" }) {
            assertThrows(AutoUpdateService.UpdateException.class,
                    () -> ReleaseAssets.checkDownload(URI.create(url), ReleaseAssets.DOWNLOAD_HOSTS), url);
        }
    }

    @Test
    void theInstallerIsToldWhichKindOfInstallToUpdate() {
        var programFiles = List.of("C:\\Program Files");
        assertEquals("/ALLUSERS", WindowsInstallerUpdater.installMode("c:\\program files\\PCPanel\\PCPanel.exe", programFiles, null));
        assertEquals("/ALLUSERS", WindowsInstallerUpdater.installMode("D:\\Apps\\PCPanel\\PCPanel.exe", programFiles, "D:\\Apps\\PCPanel\\"));
        var perUser = "C:\\Users\\me\\AppData\\Local\\Programs\\PCPanel\\PCPanel.exe";
        assertEquals("/CURRENTUSER", WindowsInstallerUpdater.installMode(perUser, programFiles, null));
        assertEquals("/CURRENTUSER", WindowsInstallerUpdater.installMode(perUser, programFiles, "")); // a blank folder holds nothing
        // next to an install for all users
        assertEquals("/CURRENTUSER", WindowsInstallerUpdater.installMode(perUser, programFiles, "C:\\Program Files\\PCPanel\\"));

        assertEquals(List.of("C:\\t\\setup.exe", "/VERYSILENT", "/SUPPRESSMSGBOXES", "/NORESTART", "/UPDATE=1", "/ALLUSERS"),
                WindowsInstallerUpdater.installCommand(Path.of("C:\\t\\setup.exe"), "/ALLUSERS"));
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
