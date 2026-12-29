package com.getpcpanel.util.version;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

/**
 * Guards {@code packaging/sign-update-manifest.sh}: what CI signs with {@code openssl} is what the app accepts. Needs
 * OpenSSL 3, as on the runner that publishes releases; macOS comes with LibreSSL.
 */
@DisabledOnOs(OS.WINDOWS)
class SignUpdateManifestScriptTest {
    private static final String SCRIPT = "packaging/sign-update-manifest.sh";
    private static final String NAME = "PCPanel-3.0.12-setup.exe";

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
    }

    @Test
    void theAppAcceptsWhatTheScriptSigns() throws Exception {
        var result = sign(privateKey, "3.0.12", "latest-snapshot");
        assertEquals(0, result.exitCode(), result.output());

        var manifest = readManifest();
        assertEquals(new UpdateManifest("3.0.12", List.of("latest-snapshot"), manifest.files()), manifest);
        manifest.requireFor(new Version(1, "latest-snapshot", "", "v3.0-SNAPSHOT Pre-Release (12)", true), null);
        try (var file = InstallerFile.open(folder.resolve(NAME))) {
            file.require(manifest.installer(NAME));
        }
    }

    @Test
    void aReleaseIsSignedForBothItsTags() throws Exception {
        var result = sign(privateKey, "3.0.12", "v3.0.12", "latest-snapshot");
        assertEquals(0, result.exitCode(), result.output());
        assertEquals(List.of("v3.0.12", "latest-snapshot"), readManifest().tags());
        assertEquals(Version.SemVer.fromName("3.0.12"), readManifest().semVer());
    }

    @Test
    void theKeyIsNeitherPrintedNorLeftBehind() throws Exception {
        var result = sign(privateKey, "3.0.12", "latest-snapshot");
        assertFalse(result.output().contains(privateKey.lines().toList().get(1)));
        try (var files = Files.list(folder)) {
            assertEquals(List.of(NAME, "trusted", UpdateManifest.FILE_NAME, UpdateManifest.SIGNATURE_NAME),
                    files.map(file -> file.getFileName().toString()).sorted().toList());
        }
    }

    @Test
    void withoutTheKeyTheBuildGoesOnWithoutAManifest() throws Exception {
        var result = sign("", "3.0.12", "latest-feature");
        assertEquals(0, result.exitCode(), result.output());
        assertTrue(result.output().startsWith("::warning::"), result.output());
        assertFalse(Files.exists(folder.resolve(UpdateManifest.FILE_NAME)));
    }

    @Test
    void aKeyTheAppDoesNotTrustStopsTheBuild() throws Exception {
        Files.writeString(folder.resolve("trusted"), "\"another key\"");
        assertNotEquals(0, sign(privateKey, "3.0.12", "latest-snapshot").exitCode());
        assertFalse(Files.exists(folder.resolve(UpdateManifest.FILE_NAME)));
    }

    @Test
    void anUnusableVersionOrAMissingInstallerStopsTheBuild() throws Exception {
        assertNotEquals(0, sign(privateKey, "3.0\"", "latest-snapshot").exitCode());
        Files.delete(folder.resolve(NAME));
        assertNotEquals(0, sign(privateKey, "3.0.12", "latest-snapshot").exitCode());
        assertFalse(Files.exists(folder.resolve(UpdateManifest.FILE_NAME)));
    }

    private UpdateManifest readManifest() throws IOException {
        return UpdateManifest.read(Files.readAllBytes(folder.resolve(UpdateManifest.FILE_NAME)), Files.readAllBytes(folder.resolve(UpdateManifest.SIGNATURE_NAME)), List.of(publicKey));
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
