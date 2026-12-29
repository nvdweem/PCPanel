package com.getpcpanel.util.version;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.URI;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.Signature;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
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
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

/** The AppImage the user has is only ever replaced by one that was signed for its channel's release. */
@DisabledOnOs(OS.WINDOWS)
class AppImageUpdaterTest {
    private static final String BASE = "https://github.com/o/r/releases/download/x/";
    private static final String TOOL = "/tool/appimageupdatetool";
    private static final String NAME = "PCPanel-3.0.12-x86_64.AppImage";
    private static final byte[] NEW = "the new AppImage".getBytes(StandardCharsets.UTF_8);
    private static final SemVer OLDER = SemVer.fromName("3.0-SNAPSHOT").withBuild(11);

    @TempDir Path folder;
    private Path appImage;
    private byte[] old;
    private KeyPair key;
    private Map<String, byte[]> assets;
    private Map<String, String> releases;
    private List<String> asked;
    private FakeTool tool;
    private AppImageUpdater updater;

    @BeforeEach
    void install() throws Exception {
        key = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        assets = new HashMap<>();
        releases = new HashMap<>();
        asked = new ArrayList<>();
        appImage = folder.resolve("My PCPanel.AppImage");
        installFrom("latest-snapshot");
        releases.put("/tags/latest-snapshot", release("latest-snapshot", "v3.0-SNAPSHOT Pre-Release (12)", true));
        sign(manifest("3.0.12", "latest-snapshot", file("latest-snapshot", NEW)));
        tool = new FakeTool();
        updater = new AppImageUpdater();
        updater.processes = tool;
        updater.objectMapper = JsonMapper.builderWithJackson2Defaults().disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).build();
    }

    @Test
    void aSignedAppImageTakesThePlaceOfTheOldOne() throws Exception {
        tool.brings = NEW;
        assertEquals("3.0-SNAPSHOT-12", update(OLDER));
        assertInstalled(NEW);
        assertEquals("rwxr-x--x", PosixFilePermissions.toString(Files.getPosixFilePermissions(appImage)));
    }

    @Test
    void aLinkToTheAppImageStaysOne() throws Exception {
        tool.brings = NEW;
        var link = Files.createSymbolicLink(Files.createDirectory(folder.resolve("bin")).resolve("pcpanel"), appImage);
        updater.update(link, TOOL, OLDER, trusted(), this::api, this::open);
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
        sign(manifest("3.0.9", "latest-snapshot", file("latest-snapshot", NEW)));
        assertRefused("another release", OLDER);
        // the stable channel's AppImage would take the user off the snapshot channel
        sign(manifest("3.0.12", "latest-snapshot", file("v3.0.12", NEW)));
        assertRefused("not part of the signed update", OLDER);

        var manifest = assets.get(UpdateManifest.FILE_NAME);
        assets.put(UpdateManifest.FILE_NAME, (new String(manifest, StandardCharsets.UTF_8) + " ").getBytes(StandardCharsets.UTF_8));
        assertRefused("not signed by PCPanel", OLDER);
        releases.put("/tags/latest-snapshot", "{\"id\": 1, \"tag_name\": \"latest-snapshot\", \"name\": \"v3.0-SNAPSHOT Pre-Release (12)\", \"prerelease\": true, \"assets\": []}");
        assertRefused("not signed for automatic updates", OLDER);
        assertEquals(0, tool.runs);
    }

    @Test
    void eachChannelIsLookedUpAsTheToolDoes() throws Exception {
        tool.brings = NEW;
        installFrom("latest");
        releases.put("/latest", release("v3.0.12", "v3.0.12", false));
        sign(manifest("3.0.12", "v3.0.12\", \"latest-snapshot", file("latest-snapshot", "another".getBytes(StandardCharsets.UTF_8)) + ", " + file("v3.0.12", NEW)));
        assertEquals("3.0.12", update(OLDER));
        assertInstalled(NEW);
        assertEquals(List.of("/latest"), asked);
    }

    @Test
    void anAppImageOfAnotherRepositoryIsNotUpdated() throws Exception {
        write("gh-releases-zsync|someone|PCPanel|latest|PCPanel-*-x86_64.AppImage.zsync");
        assertRefused("someone/PCPanel", OLDER);
        write("zsync|https://example.com/PCPanel.zsync");
        assertRefused("does not say where", OLDER);
        assertEquals(List.of(), asked);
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
        updater.update(appImage, TOOL, OLDER, List.of(), this::api, this::open);
        assertInstalled(tool.brings);
        assertEquals(List.of(), asked);
    }

    @Test
    void whatAnInterruptedUpdateLeftIsCleared() throws Exception {
        Files.writeString(Files.createDirectory(folder.resolve(AppImageUpdater.STAGING_PREFIX + "123")).resolve("x"), "x");
        tool.brings = NEW;
        update(OLDER);
        assertInstalled(NEW);
    }

    @Test
    void aFileThatIsNoAppImageHasNoSource() throws Exception {
        Files.writeString(appImage, "x".repeat(100));
        assertThrows(UpdateException.class, () -> AppImageUpdateInfo.read(appImage));
        Files.writeString(appImage, "x");
        assertThrows(IOException.class, () -> AppImageUpdateInfo.read(appImage));
    }

    private String update(@Nullable SemVer running) throws Exception {
        return updater.update(appImage, TOOL, running, trusted(), this::api, this::open);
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

    private String api(String path) {
        asked.add(path);
        return releases.get(path);
    }

    private ByteArrayInputStream open(URI url) {
        return new ByteArrayInputStream(assets.get(url.toString().substring(BASE.length())));
    }

    private void installFrom(String tag) throws IOException {
        write("gh-releases-zsync|nvdweem|PCPanel|" + tag + "|PCPanel-*-x86_64.AppImage.zsync");
    }

    /** An ELF file with nothing but the section that holds {@code updateInfo}. */
    private void write(String updateInfo) throws IOException {
        var names = "\0.upd_info\0.shstrtab\0".getBytes(StandardCharsets.US_ASCII);
        var info = updateInfo.getBytes(StandardCharsets.US_ASCII);
        var elf = ByteBuffer.allocate(64 + 3 * 64 + names.length + 1024).order(ByteOrder.LITTLE_ENDIAN);
        elf.put(new byte[] { 0x7F, 'E', 'L', 'F', 2, 1 });
        elf.putLong(40, 64).putShort(58, (short) 64).putShort(60, (short) 3).putShort(62, (short) 2);
        var namesAt = 64 + 3 * 64;
        elf.putInt(128, 1).putLong(128 + 24, namesAt + names.length).putLong(128 + 32, 1024);
        elf.putInt(192, 11).putLong(192 + 24, namesAt).putLong(192 + 32, names.length);
        elf.put(namesAt, names).put(namesAt + names.length, info);
        old = elf.array();
        Files.write(appImage, old);
        Files.setPosixFilePermissions(appImage, PosixFilePermissions.fromString("rwxr-x--x"));
    }

    private String release(String tag, String name, boolean prerelease) {
        return """
                {"id": 1, "tag_name": "%s", "name": "%s", "prerelease": %s, "html_url": "", "assets": [
                  {"name": "%s", "browser_download_url": "%s"}, {"name": "%s", "browser_download_url": "%s"}]}
                """.formatted(tag, name, prerelease, UpdateManifest.FILE_NAME, BASE + UpdateManifest.FILE_NAME, UpdateManifest.SIGNATURE_NAME, BASE + UpdateManifest.SIGNATURE_NAME);
    }

    private void sign(String manifest) throws Exception {
        var bytes = manifest.getBytes(StandardCharsets.UTF_8);
        var signer = Signature.getInstance("Ed25519");
        signer.initSign(key.getPrivate());
        signer.update(bytes);
        assets.put(UpdateManifest.FILE_NAME, bytes);
        assets.put(UpdateManifest.SIGNATURE_NAME, Base64.getEncoder().encode(signer.sign()));
    }

    private static String manifest(String version, String tags, String files) {
        return "{\"version\": \"%s\", \"tags\": [\"%s\"], \"files\": [%s]}".formatted(version, tags, files);
    }

    private static String file(String tag, byte[] contents) throws Exception {
        var sha256 = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(contents));
        return "{\"name\": \"%s\", \"sha256\": \"%s\", \"size\": %d, \"tag\": \"%s\"}".formatted(NAME, sha256, contents.length, tag);
    }

    /** appimageupdatetool: puts another file in the place of the one it is given, leaving the old one and its download beside it. */
    @Vetoed
    private static final class FakeTool extends ProcessHelper {
        @Nullable private byte[] brings;
        private int exitCode;
        private boolean timesOut;
        private int runs;

        @Override
        public Result run(Duration timeout, Map<String, String> env, String... command) {
            runs++;
            assertEquals(List.of(TOOL, "-O"), List.of(command).subList(0, 2));
            var file = Path.of(command[2]);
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
