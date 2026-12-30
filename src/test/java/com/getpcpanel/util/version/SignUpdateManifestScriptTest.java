package com.getpcpanel.util.version;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

import one.util.streamex.StreamEx;
import tools.jackson.databind.json.JsonMapper;

/**
 * Guards {@code packaging/sign-update-manifest.sh} and {@code packaging/update-notes.py}: what CI signs with {@code openssl}
 * and puts in a release's notes is what the app accepts, and a release it would refuse doesn't pass CI. Needs Python and
 * OpenSSL 3, as on the runner that publishes releases; macOS comes with LibreSSL.
 */
@DisabledOnOs(OS.WINDOWS)
class SignUpdateManifestScriptTest {
    private static final String SCRIPT = "packaging/sign-update-manifest.sh";
    private static final String NOTES_SCRIPT = "packaging/update-notes.py";
    private static final String MANIFEST = "update-manifest.json";
    private static final String SIGNATURE = MANIFEST + ".sig";
    private static final String TAG = "latest-snapshot";
    private static final String TITLE = "v3.0-SNAPSHOT Pre-Release (12)";
    private static final String NOTES = "# PCPanel\n\n- A change\n";
    private static final String NAME = "PCPanel-3.0.12-setup.exe";
    private static final String APP_IMAGE = "PCPanel-3.0.12-x86_64.AppImage";

    @TempDir Path folder;
    private String privateKey;
    private String publicKey;

    private record Result(int exitCode, String output) {
    }

    @BeforeAll
    static void needsOpenSsl() throws Exception {
        assumeTrue(Files.isRegularFile(Path.of(SCRIPT)));
        try {
            assumeTrue(run(Map.of(), "openssl", "version").output().startsWith("OpenSSL 3"), "no OpenSSL 3");
        } catch (IOException e) {
            assumeTrue(false, "no openssl");
        }
        try {
            assumeTrue(run(Map.of(), "python3", "--version").exitCode() == 0, "no Python");
        } catch (IOException e) {
            assumeTrue(false, "no Python");
        }
    }

    @BeforeEach
    void prepare() throws Exception {
        privateKey = run(Map.of(), "openssl", "genpkey", "-algorithm", "ed25519").output();
        var pem = folder.resolve("throwaway.pem");
        Files.writeString(pem, privateKey);
        publicKey = run(Map.of(), "openssl", "pkey", "-in", pem.toString(), "-pubout").output().replaceAll("-----[A-Z ]+-----|\\s", "");
        Files.delete(pem);
        Files.writeString(folder.resolve("trusted"), '"' + publicKey + '"');
        Files.writeString(folder.resolve(NAME), "the installer");
        Files.writeString(folder.resolve(APP_IMAGE), "the AppImage");
    }

    @Test
    void theAppAcceptsWhatTheScriptSigns() throws Exception {
        var result = sign(privateKey, "3.0.12", "latest-snapshot");
        assertEquals(0, result.exitCode(), result.output());

        var manifest = readManifest();
        assertEquals(new UpdateManifest("3.0.12", List.of("latest-snapshot"), manifest.files()), manifest);
        manifest.requireFor(new Version(1, "latest-snapshot", "", "v3.0-SNAPSHOT Pre-Release (12)", true), null);
        try (var file = UpdateFile.open(folder.resolve(NAME))) {
            file.require(manifest.file(NAME, "latest-snapshot"));
        }
    }

    @Test
    void aReleaseIsSignedForBothItsTags() throws Exception {
        addSnapshotCopy();
        var result = sign(privateKey, "3.0.12", "v3.0.12", "latest-snapshot");
        assertEquals(0, result.exitCode(), result.output());
        assertEquals(List.of("v3.0.12", "latest-snapshot"), readManifest().tags());
        assertEquals(Version.SemVer.fromName("3.0.12"), readManifest().semVer());
    }

    @Test
    void eachChannelHasAnAppImageOfItsOwn() throws Exception {
        addSnapshotCopy();
        assertEquals(0, sign(privateKey, "3.0.12", "v3.0.12", "latest-snapshot").exitCode());

        var manifest = readManifest();
        assertEquals(3, manifest.files().size());
        try (var own = UpdateFile.open(folder.resolve(APP_IMAGE)); var copy = UpdateFile.open(folder.resolve("snapshot-channel").resolve(APP_IMAGE))) {
            own.require(manifest.file(APP_IMAGE, "v3.0.12"));
            copy.require(manifest.file(APP_IMAGE, "latest-snapshot"));
        }
        assertEquals(manifest.file(NAME, "v3.0.12"), manifest.file(NAME, "latest-snapshot"));
    }

    /** Installs of 3.0 look a file up by its name alone and know no {@code tag}. */
    @Test
    void theInstallerIsTheOnlyFileOfItsName() throws Exception {
        assertEquals(0, sign(privateKey, "3.0.12", "latest-snapshot").exitCode());
        var installers = readManifest().files().stream().filter(file -> file.name().equals(NAME)).toList();
        assertEquals(1, installers.size());
        assertNull(installers.getFirst().tag());
    }

    @Test
    void onlyTheFilesOfThisVersionAreSigned() throws Exception {
        Files.writeString(folder.resolve("PCPanel-3.0.12-extra-setup.exe"), "something else");
        Files.writeString(folder.resolve("PCPanel-3.0.11-x86_64.AppImage"), "something else");
        assertEquals(0, sign(privateKey, "3.0.12", "latest-snapshot").exitCode());
        assertEquals(List.of(NAME, APP_IMAGE), readManifest().files().stream().map(UpdateManifest.SignedFile::name).toList());
    }

    @Test
    void theKeyIsNeitherPrintedNorLeftBehind() throws Exception {
        var result = sign(privateKey, "3.0.12", "latest-snapshot");
        assertFalse(result.output().contains(privateKey.lines().toList().get(1)));
        try (var files = Files.list(folder)) {
            assertEquals(List.of(NAME, APP_IMAGE, "trusted", MANIFEST, SIGNATURE),
                    files.map(file -> file.getFileName().toString()).sorted().toList());
        }
    }

    @Test
    void withoutTheKeyTheBuildGoesOnWithoutAManifest() throws Exception {
        var result = sign("", "3.0.12", "latest-feature");
        assertEquals(0, result.exitCode(), result.output());
        assertTrue(result.output().startsWith("::warning::"), result.output());
        assertFalse(Files.exists(folder.resolve(MANIFEST)));
    }

    @Test
    void aKeyTheAppDoesNotTrustStopsTheBuild() throws Exception {
        Files.writeString(folder.resolve("trusted"), "\"another key\"");
        assertNotEquals(0, sign(privateKey, "3.0.12", "latest-snapshot").exitCode());
        assertFalse(Files.exists(folder.resolve(MANIFEST)));
    }

    @Test
    void anUnusableVersionOrAMissingFileStopsTheBuild() throws Exception {
        assertNotEquals(0, sign(privateKey, "3.0\"", "latest-snapshot").exitCode());
        assertNotEquals(0, sign(privateKey, "3.0.12", "v3.0.12", "latest-snapshot").exitCode(), "no AppImage for the snapshot channel");
        for (var name : List.of(NAME, APP_IMAGE)) {
            var contents = Files.readString(folder.resolve(name));
            Files.delete(folder.resolve(name));
            assertNotEquals(0, sign(privateKey, "3.0.12", "latest-snapshot").exitCode(), name);
            Files.writeString(folder.resolve(name), contents);
        }
        assertFalse(Files.exists(folder.resolve(MANIFEST)));
    }

    @Test
    void theAppReadsTheManifestFromTheNotes() throws Exception {
        var notes = signedNotes();
        assertTrue(notes.startsWith(NOTES));
        assertEquals(readManifest(), UpdateManifest.inNotes(notes, List.of(publicKey)));
        // GitHub's own editor saves line endings like these
        assertEquals(readManifest(), UpdateManifest.inNotes(notes.replace("\n", "\r\n"), List.of(publicKey)));
        assertPasses(check(notes, TITLE, assets()));
    }

    @Test
    void aReleaseAndItsSnapshotCopyShareTheirNotes() throws Exception {
        addSnapshotCopy();
        assertPasses(sign(privateKey, "3.0.12", "v3.0.12", TAG));
        assertPasses(add("v3.0.12", "v3.0.12", TAG));
        var notes = Files.readString(folder.resolve("notes.md"));
        assertPasses(check("v3.0.12", notes, "v3.0.12", assets()));
        assertFails("another file", check(TAG, notes, "v3.0.12", assets()));
        assertPasses(check(TAG, notes, "v3.0.12", asset(folder.resolve(NAME)) + "," + asset(folder.resolve("snapshot-channel").resolve(APP_IMAGE))));
    }

    @Test
    void notesThatInstallsWouldRefuseStopTheBuild() throws Exception {
        assertPasses(sign(privateKey, "3.0.12", TAG));
        assertFails("does not give version", add("v3.1-SNAPSHOT Pre-Release (12)", TAG));
        assertFails("does not give version", add("v3.0-SNAPSHOT Pre-Release (13)", TAG));
        assertFails("not for latest-feature", add(TITLE, "latest-feature"));
        Files.writeString(folder.resolve("notes.md"), "x".repeat(125_000));
        assertFails("characters long", runNotes("add", "notes.md", MANIFEST, TITLE, TAG));
        Files.writeString(folder.resolve(MANIFEST), Files.readString(folder.resolve(MANIFEST)) + " ");
        assertFails("not signed", add(TITLE, TAG));
        assertEquals(NOTES, Files.readString(folder.resolve("notes.md")), "refused notes are not written");
    }

    @Test
    void anUnsignedBuildKeepsItsNotes() throws Exception {
        assertPasses(add(TITLE, "latest-feature"));
        assertEquals(NOTES, Files.readString(folder.resolve("notes.md")));
    }

    @Test
    void aReleaseThatNoLongerFitsItsManifestIsNoticed() throws Exception {
        var notes = signedNotes();
        assertFails("0 update manifests", check(NOTES, TITLE, assets()));
        assertFails("2 update manifests", check(notes + notes, TITLE, assets()));
        assertFails("does not give version", check(notes, "PCPanel 3", assets()));
        assertFails("is missing", check(notes, TITLE, asset(folder.resolve(NAME))));
        Files.writeString(folder.resolve(NAME), "the Installer");
        assertFails("another file", check(notes, TITLE, assets()));
    }

    @Test
    void aManifestLostInAnEditIsPutBack() throws Exception {
        var notes = signedNotes();
        var edited = "# PCPanel\r\n\r\n- A better change";
        for (var lost : List.of(edited, notes.replace(NOTES, edited).replaceFirst("manifest \\S{9}", "manifest "), notes + notes)) {
            assertPasses(restore(lost, notes));
            var restored = Files.readString(folder.resolve("restored.md"));
            assertTrue(restored.startsWith(lost.substring(0, 12)), restored);
            assertPasses(check(restored, TITLE, assets()));
            Files.delete(folder.resolve("restored.md"));
        }
    }

    @Test
    void anEditThatKeepsTheManifestIsLeftAlone() throws Exception {
        var notes = signedNotes();
        assertPasses(restore(notes + "\r\nMore", notes));
        assertFalse(Files.exists(folder.resolve("restored.md")));
    }

    @Test
    void onlyASignedManifestOfThisReleaseIsPutBack() throws Exception {
        var notes = signedNotes();
        assertFails("The log of the build", restore(NOTES, NOTES));
        assertPasses(sign(privateKey, "3.0.12", "latest-feature"));
        assertPasses(add(TITLE, "latest-feature"));
        assertFails("The log of the build", restore(NOTES, Files.readString(folder.resolve("notes.md"))));
        assertFails("The log of the build", restore(NOTES, notes.replaceFirst("manifest \\S+", "manifest e30=")));
        assertFalse(Files.exists(folder.resolve("restored.md")));
    }

    private String signedNotes() throws Exception {
        assertPasses(sign(privateKey, "3.0.12", TAG));
        assertPasses(add(TITLE, TAG));
        return Files.readString(folder.resolve("notes.md"));
    }

    private Result add(String title, String... tags) throws Exception {
        Files.writeString(folder.resolve("notes.md"), NOTES);
        return runNotes("add", StreamEx.of("notes.md", MANIFEST, title).append(tags).toArray(String[]::new));
    }

    private Result check(String notes, String title, String assets) throws Exception {
        return check(TAG, notes, title, assets);
    }

    private Result check(String tag, String notes, String title, String assets) throws Exception {
        writeRelease(tag, notes, title, assets);
        return runNotes("check", "release.json");
    }

    private Result restore(String notes, String before) throws Exception {
        writeRelease(TAG, notes, TITLE, assets());
        Files.writeString(folder.resolve("event.json"), "{\"changes\": {\"body\": {\"from\": %s}}}".formatted(json(before)));
        return runNotes("restore", "release.json", "event.json", "restored.md");
    }

    private void writeRelease(String tag, String notes, String title, String assets) throws IOException {
        Files.writeString(folder.resolve("release.json"), "{\"tag_name\": \"%s\", \"name\": \"%s\", \"body\": %s, \"assets\": [%s]}".formatted(tag, title, json(notes), assets));
    }

    private static String json(String text) {
        return JsonMapper.builder().build().writeValueAsString(text);
    }

    private String assets() throws Exception {
        return asset(folder.resolve(NAME)) + "," + asset(folder.resolve(APP_IMAGE));
    }

    /** As GitHub's API describes a file of a release. */
    private static String asset(Path file) throws Exception {
        var sha256 = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(file)));
        return "{\"name\": \"%s\", \"size\": %d, \"digest\": \"sha256:%s\"}".formatted(file.getFileName(), Files.size(file), sha256);
    }

    /** Runs the notes script; the names of files are those in {@link #folder}. */
    private Result runNotes(String command, String... arguments) throws Exception {
        var files = StreamEx.of(arguments).map(argument -> argument.matches(".*\\.(md|json)") ? folder.resolve(argument).toString() : argument);
        return run(Map.of("TRUSTED_KEYS_FILE", folder.resolve("trusted").toString()), StreamEx.of("python3", NOTES_SCRIPT, command).append(files).toArray(String[]::new));
    }

    private static void assertPasses(Result result) {
        assertEquals(0, result.exitCode(), result.output());
    }

    private static void assertFails(String reason, Result result) {
        assertNotEquals(0, result.exitCode(), result.output());
        assertTrue(result.output().contains(reason), result.output());
    }

    private void addSnapshotCopy() throws IOException {
        Files.writeString(Files.createDirectory(folder.resolve("snapshot-channel")).resolve(APP_IMAGE), "the AppImage of the snapshot channel");
    }

    private UpdateManifest readManifest() throws IOException {
        return UpdateManifest.read(Files.readAllBytes(folder.resolve(MANIFEST)), Files.readAllBytes(folder.resolve(SIGNATURE)), List.of(publicKey));
    }

    private Result sign(String key, String version, String... tags) throws Exception {
        var command = new ArrayList<>(List.of("bash", SCRIPT, folder.toString(), version));
        command.addAll(List.of(tags));
        return run(Map.of("UPDATE_SIGNING_KEY", key, "TRUSTED_KEYS_FILE", folder.resolve("trusted").toString(), "RUNNER_TEMP", folder.toString()), command.toArray(String[]::new));
    }

    private static Result run(Map<String, String> env, String... command) throws Exception {
        var builder = new ProcessBuilder(command).redirectErrorStream(true);
        builder.environment().putAll(env);
        var process = builder.start();
        String output;
        try (var in = process.getInputStream()) {
            output = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
        assertTrue(process.waitFor(60, TimeUnit.SECONDS), command[0] + " timed out");
        return new Result(process.exitValue(), output);
    }
}
