package com.getpcpanel.util.version;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.Signature;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.getpcpanel.util.version.AutoUpdateService.UpdateException;
import com.getpcpanel.util.version.Version.SemVer;
import com.getpcpanel.util.version.WindowsInstallerUpdater.Download;

/** Only the installer that was signed for a release is ever handed over to be run. */
class SignedUpdateTest {
    private static final String BASE = "https://github.com/o/r/releases/download/x/";
    private static final String NAME = "PCPanel-3.0.12-setup.exe";
    private static final byte[] INSTALLER = "the installer".getBytes(StandardCharsets.UTF_8);
    private static final Version SNAPSHOT = new Version(1, "snapshot-3.0.12", "", "v3.0-SNAPSHOT Pre-Release (12)", true);
    private static final SemVer OLDER = SemVer.fromName("3.0-SNAPSHOT").withBuild(11);

    @TempDir Path folder;
    private KeyPair key;
    private Map<String, byte[]> assets;
    private String notes;

    @BeforeEach
    void publish() throws Exception {
        key = newKey();
        assets = new HashMap<>();
        assets.put(NAME, INSTALLER);
        sign(manifest("3.0.12", "snapshot-3.0.12", NAME, INSTALLER));
    }

    @Test
    void aSignedInstallerIsHandedOver() throws Exception {
        try (var file = fetch(SNAPSHOT, OLDER, publicKey(key))) {
            assertEquals(folder.resolve(NAME), file.path());
            assertArrayEquals(INSTALLER, Files.readAllBytes(file.path()));
        }
    }

    @Test
    void anyTrustedKeyWillDo() throws Exception {
        fetch(SNAPSHOT, OLDER, publicKey(newKey()), publicKey(key)).close();
    }

    @Test
    void anotherKeyIsRefused() throws Exception {
        assertRefused("not signed by PCPanel", SNAPSHOT, OLDER, publicKey(newKey()));
    }

    @Test
    void anAlteredManifestIsRefused() {
        var parts = notes.split(" ");
        var manifest = new String(Base64.getDecoder().decode(parts[parts.length - 3]), StandardCharsets.UTF_8);
        notes = notes(manifest + " ", parts[parts.length - 2]);
        assertRefused("not signed by PCPanel", SNAPSHOT, OLDER);
    }

    @Test
    void anUnusableSignatureIsRefused() {
        for (var signature : new String[] { "=", "A", "AAAA" }) {
            notes = notes("{}", signature);
            assertRefused("not signed by PCPanel", SNAPSHOT, OLDER);
        }
        notes = "<!-- pcpanel-update-manifest A AAAA -->";
        assertRefused("could not be read", SNAPSHOT, OLDER);
    }

    @Test
    void anAlteredInstallerIsRefused() {
        assets.put(NAME, "the Installer".getBytes(StandardCharsets.UTF_8));
        assertRefused("damaged or was changed", SNAPSHOT, OLDER);
    }

    @Test
    void anInstallerOfAnotherSizeIsRefused() throws Exception {
        assets.put(NAME, "the installer and more".getBytes(StandardCharsets.UTF_8));
        assertRefused("damaged or was changed", SNAPSHOT, OLDER);
        assets.put(NAME, "the".getBytes(StandardCharsets.UTF_8));
        assertRefused("damaged or was changed", SNAPSHOT, OLDER);
        // the size counts on its own
        assets.put(NAME, INSTALLER);
        sign(manifest("3.0.12", "snapshot-3.0.12", NAME, INSTALLER).replace("\"size\": 13", "\"size\": 14"));
        assertRefused("damaged or was changed", SNAPSHOT, OLDER);
    }

    @Test
    void anUnlistedInstallerIsRefused() throws Exception {
        sign(manifest("3.0.12", "snapshot-3.0.12", "PCPanel-3.0.11-setup.exe", INSTALLER));
        assertRefused("not part of the signed update", SNAPSHOT, OLDER);
    }

    @Test
    void theManifestOfAnotherReleaseIsRefused() throws Exception {
        sign(manifest("3.0.12", "test-feature-3.0.12", NAME, INSTALLER));
        assertRefused("another release", SNAPSHOT, OLDER);
        // an earlier build, published as a newer one
        sign(manifest("3.0.9", "snapshot-3.0.12", NAME, INSTALLER));
        assertRefused("another release", SNAPSHOT, OLDER);
    }

    @Test
    void anOlderVersionIsNoUpdate() throws Exception {
        assertRefused("older than", SNAPSHOT, SemVer.fromName("3.0-SNAPSHOT").withBuild(13));
        assertRefused("older than", SNAPSHOT, SemVer.fromName("3.0")); // a development build comes before its release
        fetch(SNAPSHOT, SemVer.fromName("3.0-SNAPSHOT").withBuild(12), publicKey(key)).close();
    }

    @Test
    void reinstallingMayTakeAnOlderBuildOfTheChannel() throws Exception {
        fetch(SNAPSHOT, null, publicKey(key)).close();
    }

    @Test
    void aReleaseIsToldFromADevelopmentBuildByItsTag() throws Exception {
        sign(manifest("3.0.12", "v3.0.12", NAME, INSTALLER));
        fetch(new Version(1, "v3.0.12", "", "v3.0.12", false), OLDER, publicKey(key)).close();
        Files.delete(folder.resolve(NAME));
        // 3.0.12 is the release here, not build 12 of 3.0
        assertRefused("another release", new Version(1, "v3.0.12", "", "v3.0-SNAPSHOT Pre-Release (12)", true), OLDER);
    }

    /** Installs that only know {@code latest-snapshot} get a build there that is signed for it as well. */
    @Test
    void oneBuildCanBeSignedForTwoTags() throws Exception {
        sign(manifest("3.0.12", "snapshot-3.0.12\", \"latest-snapshot", NAME, INSTALLER));
        fetch(SNAPSHOT, OLDER, publicKey(key)).close();
        fetch(new Version(2, "latest-snapshot", "", "v3.0-SNAPSHOT Pre-Release (12)", true), OLDER, publicKey(key)).close();
    }

    @Test
    void aReleaseWithoutAManifestIsRefused() {
        for (var without : new String[] { "", "Only the changes", "<!-- pcpanel-update-manifest -->", notes.replace(" -->", "") }) {
            notes = without;
            assertRefused("not signed for automatic updates", SNAPSHOT, OLDER);
        }
    }

    @Test
    void theManifestIsFoundWhereverItIsInTheNotes() throws Exception {
        notes = notes.replace("\n", "\r\n") + "\r\n\r\nA line added by hand";
        fetch(SNAPSHOT, OLDER, publicKey(key)).close();
    }

    @Test
    void withoutTrustedKeysNothingIsChecked() throws Exception {
        WindowsInstallerUpdater.fetchInstaller(new Download(SNAPSHOT, BASE + NAME, ""), List.of(), OLDER, folder, this::open).close();
        assertTrue(Files.exists(folder.resolve(NAME)));
    }

    @Test
    void theTrustedKeysAreEd25519Keys() throws Exception {
        for (var trusted : UpdateSource.TRUSTED_KEYS) {
            assertEquals("EdDSA", KeyFactory.getInstance("Ed25519").generatePublic(new X509EncodedKeySpec(Base64.getDecoder().decode(trusted))).getAlgorithm());
        }
    }

    @Test
    void theSelfTestPasses() {
        assertDoesNotThrow(UpdateSelfTest::run);
    }

    @Test
    void anInstallUnderProgramFilesDownloadsIntoItsOwnFolder() throws Exception {
        var download = WindowsInstallerUpdater.createDownloadFolder(folder);
        assertEquals(folder.resolve(WindowsInstallerUpdater.PROTECTED_FOLDER), download.getParent());
        assertEquals(List.of(download.toFile()), WindowsInstallerUpdater.leftovers(folder));

        var temp = WindowsInstallerUpdater.createDownloadFolder(null);
        try {
            assertFalse(temp.startsWith(folder));
            assertEquals(List.of(), WindowsInstallerUpdater.leftovers(null));
        } finally {
            Files.delete(temp);
        }
    }

    private void assertRefused(String reason, Version release, SemVer running) {
        assertRefused(reason, release, running, publicKey(key));
    }

    private void assertRefused(String reason, Version release, SemVer running, String trusted) {
        var refusal = assertThrows(UpdateException.class, () -> fetch(release, running, trusted));
        assertTrue(refusal.getMessage().contains(reason), refusal.getMessage());
        assertFalse(Files.exists(folder.resolve(NAME)), "a refused installer is deleted");
    }

    private UpdateFile fetch(Version release, SemVer running, String... trusted) throws IOException, InterruptedException {
        var download = new Download(release, BASE + NAME, notes);
        return WindowsInstallerUpdater.fetchInstaller(download, List.of(trusted), running, folder, this::open);
    }

    private ByteArrayInputStream open(URI url) {
        return new ByteArrayInputStream(assets.get(url.toString().substring(BASE.length())));
    }

    private void sign(String manifest) throws Exception {
        var bytes = manifest.getBytes(StandardCharsets.UTF_8);
        var signer = Signature.getInstance("Ed25519");
        signer.initSign(key.getPrivate());
        signer.update(bytes);
        notes = notes(manifest, Base64.getEncoder().encodeToString(signer.sign()));
    }

    private static String notes(String manifest, String signature) {
        return "# Changes\n\n- One\n\n<!-- pcpanel-update-manifest " + Base64.getEncoder().encodeToString(manifest.getBytes(StandardCharsets.UTF_8)) + " " + signature + " -->";
    }

    private static String manifest(String version, String tag, String name, byte[] installer) throws Exception {
        var sha256 = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(installer));
        return "{\"version\": \"%s\", \"tags\": [\"%s\"], \"files\": [{\"name\": \"%s\", \"sha256\": \"%s\", \"size\": %d}]}".formatted(version, tag, name, sha256, installer.length);
    }

    private static KeyPair newKey() throws Exception {
        return KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
    }

    private static String publicKey(KeyPair pair) {
        return Base64.getEncoder().encodeToString(pair.getPublic().getEncoded());
    }
}
