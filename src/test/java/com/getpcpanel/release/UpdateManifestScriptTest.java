package com.getpcpanel.release;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.getpcpanel.util.version.UpdateSignatures;

/**
 * Runs the CI signing scripts ({@code packaging/update-manifest.sh} and the key scripts next to it) against the Java
 * verifier the app uses, so the two cannot drift apart. Skipped without bash, OpenSSL 3 and jq.
 */
class UpdateManifestScriptTest {
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final Pattern KEY_ID = Pattern.compile("Key id \\(pin in UpdateSource.UPDATE_KEYS\\): ([0-9a-f]{64})");
    private static String bash;

    @TempDir Path dir;
    private final Map<Path, String> keyIds = new java.util.HashMap<>();

    @BeforeAll
    static void findTools() throws Exception {
        bash = BashScript.findWorkingBash();
        assumeTrue(bash != null, "no working bash on this machine");
        assumeTrue(run(Map.of(), "-c", "openssl genpkey -algorithm ed25519 >/dev/null && jq --version >/dev/null").exit() == 0,
                "OpenSSL 3 with Ed25519 and jq are needed");
    }

    @Test
    void theAppVerifiesWhatCiSigns() throws Exception {
        var a = newKey("a.pem");
        var assets = Files.createDirectories(dir.resolve("assets"));
        Files.writeString(assets.resolve("PCPanel-2.7.0-setup.exe"), "installer");
        Files.writeString(assets.resolve("pcpanel-update.json"), "a previous manifest, not listed");
        var commit = "0123456789abcdef".repeat(4);

        var envelope = sign(a, assets, Path.of("packaging/update-keys/endorsements.json"), "stable=" + commit);
        var payload = UpdateSignatures.verify(MAPPER, envelope, Set.of(keyId(a)), Set.of());
        var manifest = MAPPER.readTree(payload);

        assertEquals(1, manifest.path("format").asInt());
        assertEquals("nvdweem/PCPanel", manifest.path("repository").asText());
        assertEquals("v2.7.0", manifest.path("tag").asText());
        assertEquals("2.7.0", manifest.path("version").asText());
        assertEquals(1, manifest.path("files").size());
        assertEquals(sha256("installer"), manifest.path("files").path("PCPanel-2.7.0-setup.exe").asText());
        assertEquals(commit, manifest.path("flatpak").path("stable").asText());
    }

    /** Endorsing a new key with the pinned one is all a rotation needs: an install that only pins A accepts B. */
    @Test
    void anEndorsedKeyRotatesWithoutAnUpdateInBetween() throws Exception {
        var a = newKey("a.pem");
        var b = newKey("b.pem");
        var assets = Files.createDirectories(dir.resolve("assets"));
        Files.writeString(assets.resolve("PCPanel-2.7.0-setup.exe"), "installer");
        var endorsements = Files.writeString(dir.resolve("endorsements.json"), "[]");

        var unendorsed = sign(b, assets, endorsements);
        assertThrows(UpdateSignatures.UntrustedUpdateException.class, () -> UpdateSignatures.verify(MAPPER, unendorsed, Set.of(keyId(a)), Set.of()));

        var result = run(Map.of(), "packaging/update-keys/endorse.sh", a.toString(), b.toString(), endorsements.toString());
        assertEquals(0, result.exit(), result.output());
        var endorsed = sign(b, assets, endorsements);
        UpdateSignatures.verify(MAPPER, endorsed, Set.of(keyId(a)), Set.of());
    }

    /** rebuild-macos-dmg.yml adds a late .dmg: the result still verifies and lists the old and the new file. */
    @Test
    void addingAFileKeepsTheManifestVerifiable() throws Exception {
        var a = newKey("a.pem");
        var other = newKey("other.pem");
        var assets = Files.createDirectories(dir.resolve("assets"));
        Files.writeString(assets.resolve("PCPanel-2.7.0-setup.exe"), "installer");
        var envelope = Files.write(dir.resolve("pcpanel-update.json"), sign(a, assets, Path.of("packaging/update-keys/endorsements.json")));
        var dmg = Files.writeString(dir.resolve("PCPanel-2.7.0-arm64.dmg"), "disk image");

        var added = run(Map.of("UPDATE_SIGNING_KEY", Files.readString(a)), "packaging/update-manifest-add.sh", envelope.toString(), dmg.toString());
        assertEquals(0, added.exit(), added.output());
        var files = MAPPER.readTree(UpdateSignatures.verify(MAPPER, added.output().getBytes(StandardCharsets.UTF_8), Set.of(keyId(a)), Set.of())).path("files");
        assertEquals(sha256("installer"), files.path("PCPanel-2.7.0-setup.exe").asText());
        assertEquals(sha256("disk image"), files.path("PCPanel-2.7.0-arm64.dmg").asText());

        // Only the key that signed it may extend it.
        assertTrue(run(Map.of("UPDATE_SIGNING_KEY", Files.readString(other)), "packaging/update-manifest-add.sh", envelope.toString(), dmg.toString()).exit() != 0);
    }

    @Test
    void theCommittedEndorsementsAreAList() throws Exception {
        assertTrue(MAPPER.readTree(Path.of("packaging/update-keys/endorsements.json").toFile()).isArray());
    }

    private Path newKey(String name) throws Exception {
        var key = dir.resolve(name);
        var result = run(Map.of(), "packaging/update-keys/new-key.sh", key.toString());
        assertEquals(0, result.exit(), result.output());
        var id = KEY_ID.matcher(result.output());
        assertTrue(id.find(), result.output());
        keyIds.put(key, id.group(1));
        assertTrue(run(Map.of(), "packaging/update-keys/new-key.sh", key.toString()).exit() != 0, "new-key.sh overwrote an existing key");
        return key;
    }

    /** The key id new-key.sh printed for this key. */
    private String keyId(Path key) {
        return keyIds.get(key);
    }

    private byte[] sign(Path key, Path assets, Path endorsements, String... flatpak) throws Exception {
        var args = new ArrayList<>(List.of("packaging/update-manifest.sh", "nvdweem/PCPanel", "v2.7.0", "2.7.0", assets.toString()));
        args.addAll(List.of(flatpak));
        var result = run(Map.of("UPDATE_SIGNING_KEY", Files.readString(key), "UPDATE_ENDORSEMENTS", endorsements.toString()), args.toArray(String[]::new));
        assertEquals(0, result.exit(), result.output());
        return result.output().getBytes(StandardCharsets.UTF_8);
    }

    private static String sha256(String text) throws Exception {
        return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
    }

    private record Result(int exit, String output) {}

    private static Result run(Map<String, String> env, String... args) throws IOException, InterruptedException {
        var command = new ArrayList<String>();
        command.add(bash);
        command.addAll(List.of(args));
        var pb = new ProcessBuilder(command);
        pb.environment().putAll(env);
        pb.redirectError(ProcessBuilder.Redirect.DISCARD);
        var process = pb.start();
        String out;
        try (var in = process.getInputStream()) {
            out = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
        assertTrue(process.waitFor(60, TimeUnit.SECONDS), String.join(" ", args) + " timed out");
        return new Result(process.exitValue(), out);
    }
}
