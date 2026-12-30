package com.getpcpanel.util.version;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.Signature;
import java.time.Duration;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

import javax.annotation.Nullable;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

import com.getpcpanel.util.os.FakeProcess;
import com.getpcpanel.util.os.ProcessHelper;
import com.getpcpanel.util.version.AutoUpdateService.UpdateException;
import com.getpcpanel.util.version.Version.SemVer;

import jakarta.enterprise.inject.Vetoed;
import tools.jackson.databind.node.JsonNodeFactory;

/** The AppImage the user has is only ever replaced by one that was signed for its channel's release. */
@DisabledOnOs(OS.WINDOWS)
class AppImageUpdaterTest {
    private static final String TOOL = "/tool/appimageupdatetool";
    private static final String NAME = "PCPanel-3.0.12-x86_64.AppImage";
    private static final byte[] NEW = "the new AppImage".getBytes(StandardCharsets.UTF_8);
    private static final SemVer OLDER = SemVer.fromName("3.0-SNAPSHOT").withBuild(11);

    @TempDir Path folder;
    private Path appImage;
    private byte[] old;
    private KeyPair key;
    private String notes;
    private Version release;
    private FakeTool tool;
    private AppImageUpdater updater;

    @BeforeEach
    void install() throws Exception {
        key = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        appImage = folder.resolve("My PCPanel.AppImage");
        install("the old AppImage");
        release = new Version(1, "snapshot-3.0.12", "", "v3.0-SNAPSHOT Pre-Release (12)", true);
        sign(manifest("3.0.12", "snapshot-3.0.12", file(NAME, NEW)));
        tool = new FakeTool();
        updater = new AppImageUpdater();
        updater.processes = tool;
    }

    @Test
    void aSignedAppImageTakesThePlaceOfTheOldOne() throws Exception {
        tool.brings = NEW;
        update(OLDER);
        assertInstalled(NEW);
        assertEquals("rwxr-x--x", PosixFilePermissions.toString(Files.getPosixFilePermissions(appImage)));
    }

    @Test
    void theToolIsToldWhichReleaseToUpdateFrom() throws Exception {
        tool.brings = NEW;
        release = new Version(2, "v3.0.12", "", "v3.0.12", false);
        sign(manifest("3.0.12", "v3.0.12", file(NAME, NEW)));
        update(OLDER);
        assertInstalled(NEW);
        assertEquals("gh-releases-zsync|nvdweem|PCPanel|v3.0.12|PCPanel-*-x86_64.AppImage.zsync", tool.source);
    }

    @Test
    void aLinkToTheAppImageStaysOne() throws Exception {
        tool.brings = NEW;
        var link = Files.createSymbolicLink(Files.createDirectory(folder.resolve("bin")).resolve("pcpanel"), appImage);
        updater.update(link, TOOL, target(), OLDER, trusted());
        assertTrue(Files.isSymbolicLink(link));
        assertInstalled(NEW);
    }

    @Test
    void anotherAppImageThanTheSignedOneIsRefused() {
        tool.brings = "the New AppImage".getBytes(StandardCharsets.UTF_8);
        assertRefused("damaged or was changed", OLDER);
        tool.brings = "the new AppImage and more".getBytes(StandardCharsets.UTF_8);
        assertRefused("damaged or was changed", OLDER);
        assertRefused("damaged or was changed", null);
    }

    @Test
    void aFailingToolLeavesTheAppImageAsItIs() {
        tool.brings = "half of".getBytes(StandardCharsets.UTF_8);
        tool.exitCode = 1;
        assertRefused("exited with code 1", OLDER);
        tool.timesOut = true;
        assertRefused("did not finish", OLDER);
    }

    @Test
    void whatCannotBeInstalledIsNotDownloaded() throws Exception {
        tool.brings = NEW;
        assertRefused("older than", SemVer.fromName("3.0-SNAPSHOT").withBuild(13));

        // an earlier build of the channel, published as a newer one
        sign(manifest("3.0.9", "snapshot-3.0.12", file(NAME, NEW)));
        assertRefused("another release", OLDER);
        sign(manifest("3.0.12", "snapshot-3.0.12", file("PCPanel-3.0.11-x86_64.AppImage", NEW)));
        assertRefused("not part of the signed update", OLDER);

        notes = notes.replaceFirst("manifest \\S+", "manifest " + Base64.getEncoder().encodeToString("{}".getBytes(StandardCharsets.UTF_8)));
        assertRefused("not signed by PCPanel", OLDER);
        notes = "";
        assertRefused("not signed for automatic updates", OLDER);
        assertEquals(0, tool.runs);
    }

    @Test
    void nothingNewerIsNoUpdateButCanBeReinstalled() throws Exception {
        assertRefused("found no update", OLDER);
        update(null);
        assertInstalled(old);
    }

    @Test
    void reinstallingMayTakeAnOlderBuildOfTheChannel() throws Exception {
        tool.brings = NEW;
        update(null);
        assertInstalled(NEW);
    }

    @Test
    void withoutTrustedKeysNothingIsChecked() throws Exception {
        tool.brings = "anything".getBytes(StandardCharsets.UTF_8);
        updater.update(appImage, TOOL, target(), OLDER, List.of());
        assertInstalled(tool.brings);
    }

    @Test
    void whatAnInterruptedUpdateLeftIsCleared() throws Exception {
        Files.writeString(Files.createDirectory(folder.resolve(AppImageUpdater.STAGING_PREFIX + "123")).resolve("x"), "x");
        tool.brings = NEW;
        update(OLDER);
        assertInstalled(NEW);
    }

    private void update(@Nullable SemVer running) throws Exception {
        updater.update(appImage, TOOL, target(), running, trusted());
    }

    private List<String> trusted() {
        return List.of(Base64.getEncoder().encodeToString(key.getPublic().getEncoded()));
    }

    private void assertRefused(String reason, @Nullable SemVer running) {
        var refusal = assertThrows(UpdateException.class, () -> update(running));
        assertTrue(refusal.getMessage().contains(reason), refusal.getMessage());
        try {
            assertInstalled(Files.readAllBytes(appImage).length == old.length ? old : new byte[0]);
        } catch (IOException e) {
            throw new AssertionError(e);
        }
    }

    /** The AppImage holds {@code contents}, and nothing of the update is left beside it. */
    private void assertInstalled(byte[] contents) throws IOException {
        assertEquals(HexFormat.of().formatHex(contents), HexFormat.of().formatHex(Files.readAllBytes(appImage)));
        try (var files = Files.list(folder)) {
            assertFalse(files.anyMatch(file -> file.getFileName().toString().startsWith(AppImageUpdater.STAGING_PREFIX)));
        }
    }

    private ReleaseChoice target() {
        return new ReleaseChoice(release, JsonNodeFactory.instance.objectNode().put("body", notes));
    }

    private void install(String contents) throws IOException {
        old = contents.getBytes(StandardCharsets.UTF_8);
        Files.write(appImage, old);
        Files.setPosixFilePermissions(appImage, PosixFilePermissions.fromString("rwxr-x--x"));
    }

    private void sign(String manifest) throws Exception {
        var bytes = manifest.getBytes(StandardCharsets.UTF_8);
        var signer = Signature.getInstance("Ed25519");
        signer.initSign(key.getPrivate());
        signer.update(bytes);
        notes = "Changes <!-- pcpanel-update-manifest " + Base64.getEncoder().encodeToString(bytes) + " " + Base64.getEncoder().encodeToString(signer.sign()) + " -->";
    }

    private static String manifest(String version, String tags, String files) {
        return "{\"version\": \"%s\", \"tags\": [\"%s\"], \"files\": [%s]}".formatted(version, tags, files);
    }

    private static String file(String name, byte[] contents) throws Exception {
        var sha256 = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(contents));
        return "{\"name\": \"%s\", \"sha256\": \"%s\", \"size\": %d}".formatted(name, sha256, contents.length);
    }

    /** appimageupdatetool: puts another file in the place of the one it is given, leaving the old one and its download beside it. */
    @Vetoed
    private static final class FakeTool extends ProcessHelper {
        @Nullable private byte[] brings;
        private int exitCode;
        private boolean timesOut;
        private int runs;
        private String source;

        @Override
        public Result run(Duration timeout, Map<String, String> env, String... command) {
            runs++;
            assertEquals(List.of(TOOL, "-O", "-u"), List.of(command).subList(0, 3));
            source = command[3];
            var file = Path.of(command[4]);
            try {
                assertEquals("rwx------", PosixFilePermissions.toString(Files.getPosixFilePermissions(file.getParent())));
                if (brings != null) {
                    var part = file.resolveSibling(file.getFileName() + ".part");
                    Files.write(part, brings);
                    if (exitCode == 0) {
                        Files.move(file, file.resolveSibling(file.getFileName() + ".zs-old"));
                        Files.move(part, file);
                    }
                }
            } catch (IOException e) {
                throw new AssertionError(e);
            }
            return new Result(timesOut, exitCode, List.of(), List.of());
        }

        @Override
        protected ProcessBuilder builder(String... command) {
            return new ProcessBuilder(FakeProcess.command("fail", "1", "unexpected"));
        }
    }
}
