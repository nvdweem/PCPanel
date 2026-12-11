package com.getpcpanel.util.version;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.getpcpanel.util.version.AppImageUpdater.UpdateInfo;

/** The platform-specific pieces of the self-updaters that run without the platform. */
class UpdaterPartsTest {
    @TempDir Path dir;

    private static UpdateManifest manifest(Map<String, String> files, Map<String, String> flatpak) {
        return new UpdateManifest(UpdateSource.GITHUB_REPO, "v2.7.0", "2.7.0", files, flatpak);
    }

    @Test
    void requireFileAcceptsOnlyTheSignedContent() throws Exception {
        var file = Files.writeString(dir.resolve("PCPanel-2.7.0-setup.exe"), "installer");
        var sum = SignedReleases.sha256(file);
        SignedReleases.requireFile(manifest(Map.of("PCPanel-2.7.0-setup.exe", sum.toUpperCase()), Map.of()), "PCPanel-2.7.0-setup.exe", file);

        var changed = assertThrows(AutoUpdateService.UpdateException.class,
                () -> SignedReleases.requireFile(manifest(Map.of("PCPanel-2.7.0-setup.exe", "0".repeat(64)), Map.of()), "PCPanel-2.7.0-setup.exe", file));
        assertTrue(changed.getMessage().contains("not the file release v2.7.0 published"), changed.getMessage());
        var missing = assertThrows(AutoUpdateService.UpdateException.class,
                () -> SignedReleases.requireFile(manifest(Map.of("other", sum), Map.of()), "PCPanel-2.7.0-setup.exe", file));
        assertTrue(missing.getMessage().contains("does not list"), missing.getMessage());
    }

    @Test
    void flatpakTakesOnlyACommitTheReleaseSigned() {
        var commit = "ab".repeat(32);
        var manifest = manifest(Map.of(), Map.of("stable", commit, "snapshot", "not-a-commit"));
        assertEquals(commit, FlatpakUpdater.signedCommit(manifest, "stable"));
        assertThrows(AutoUpdateService.UpdateException.class, () -> FlatpakUpdater.signedCommit(manifest, "snapshot"));
        assertThrows(AutoUpdateService.UpdateException.class, () -> FlatpakUpdater.signedCommit(manifest, "test"));
        assertEquals(Map.of("stable", "latest", "snapshot", "latest-snapshot"), FlatpakUpdater.CHANNEL_RELEASES);
    }

    @Test
    void appImageUpdateInformation() {
        var latest = UpdateInfo.parse("gh-releases-zsync|nvdweem|PCPanel|latest|PCPanel-*-x86_64.AppImage.zsync");
        assertEquals(new UpdateInfo("nvdweem/PCPanel", "latest"), latest);
        assertTrue(latest.latest());
        var snapshot = UpdateInfo.parse("gh-releases-zsync|nvdweem|PCPanel|latest-snapshot|PCPanel-*-x86_64.AppImage.zsync");
        assertFalse(snapshot.latest());
        assertEquals("latest-snapshot", snapshot.tag());
        assertNull(UpdateInfo.parse("zsync|https://example.com/x.zsync"));
        assertNull(UpdateInfo.parse(""));
    }

    @Test
    void appImageUpdateInformationIsReadFromItsElfSection() throws Exception {
        var text = "gh-releases-zsync|nvdweem|PCPanel|latest-snapshot|PCPanel-*-x86_64.AppImage.zsync";
        var elf = Files.write(dir.resolve("PCPanel.AppImage"), elf(".upd_info", text));
        assertEquals(new UpdateInfo("nvdweem/PCPanel", "latest-snapshot"), UpdateInfo.read(elf));

        assertNull(UpdateInfo.read(Files.write(dir.resolve("other.AppImage"), elf(".other", text))));
        assertNull(UpdateInfo.read(Files.writeString(dir.resolve("text"), "not an ELF file at all, but long enough to hold a header ............")));
        assertNull(UpdateInfo.read(Files.writeString(dir.resolve("short"), "x")));
    }

    @Test
    void macBundleOfTheRunningExecutable() {
        assertEquals(Path.of("/Applications/PCPanel.app"), MacAppUpdater.bundleOf(Path.of("/Applications/PCPanel.app/Contents/MacOS/PCPanel")));
        assertNull(MacAppUpdater.bundleOf(Path.of("/usr/local/bin/PCPanel")));
        assertNull(MacAppUpdater.bundleOf(Path.of("/Applications/PCPanel/Contents/MacOS/PCPanel")));
        assertNull(MacAppUpdater.bundleOf(Path.of("/x/Contents/MacOS/PCPanel")));
    }

    @Test
    void macDiskImageForThisArchitecture() {
        assertTrue(MacAppUpdater.assetPattern("aarch64").matcher("PCPanel-2.6.0-arm64.dmg").matches());
        assertFalse(MacAppUpdater.assetPattern("aarch64").matcher("PCPanel-2.6.0-x86_64.dmg").matches());
        assertTrue(MacAppUpdater.assetPattern("x86_64").matcher("PCPanel-2.6.1.163-x86_64.dmg").matches());
        assertFalse(MacAppUpdater.assetPattern("x86_64").matcher("PCPanel-2.6.0-arm64.dmg").matches());
    }

    @Test
    void appImageAssetPattern() {
        assertTrue(AppImageUpdater.APPIMAGE_ASSET.matcher("PCPanel-2.6.1.163-x86_64.AppImage").matches());
        assertFalse(AppImageUpdater.APPIMAGE_ASSET.matcher("PCPanel-2.6.1.163-x86_64.AppImage.zsync").matches());
    }

    /** A minimal little-endian ELF64 file: a null section, the named section holding {@code text}, and the name table. */
    private static byte[] elf(String sectionName, String text) {
        var names = ("\0" + sectionName + "\0.shstrtab\0").getBytes(StandardCharsets.US_ASCII);
        var content = java.util.Arrays.copyOf((text + "\0").getBytes(StandardCharsets.UTF_8), 1024);
        var contentOffset = 64;
        var namesOffset = contentOffset + content.length;
        var sectionTable = namesOffset + names.length;
        var header = ByteBuffer.allocate(64).order(ByteOrder.LITTLE_ENDIAN);
        header.putInt(0, 0x464c457f).put(4, (byte) 2).put(5, (byte) 1).put(6, (byte) 1);
        header.putLong(0x28, sectionTable).putShort(0x3a, (short) 64).putShort(0x3c, (short) 3).putShort(0x3e, (short) 2);
        var sections = ByteBuffer.allocate(3 * 64).order(ByteOrder.LITTLE_ENDIAN);
        sections.putInt(64, 1).putLong(64 + 0x18, contentOffset).putLong(64 + 0x20, content.length);
        sections.putInt(128, 1 + sectionName.length() + 1).putLong(128 + 0x18, namesOffset).putLong(128 + 0x20, names.length);
        var out = new ByteArrayOutputStream();
        out.writeBytes(header.array());
        out.writeBytes(content);
        out.writeBytes(names);
        out.writeBytes(sections.array());
        return out.toByteArray();
    }
}
