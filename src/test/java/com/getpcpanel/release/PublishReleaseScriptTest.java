package com.getpcpanel.release;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

import one.util.streamex.StreamEx;

/**
 * Guards {@code packaging/publish-release.sh} and {@code packaging/prune-releases.sh} against a {@code gh} that keeps its
 * releases in a file ({@code <id> <draft> <tag>} a line) and writes down what it was asked to change.
 */
@DisabledOnOs(OS.WINDOWS)
class PublishReleaseScriptTest {
    private static final String GH = """
            #!/usr/bin/env bash
            cd "$FAKE_GH"
            method=GET; path=; jq=
            if [ "$1 $2" = "release upload" ]; then echo "upload $3" >> calls; exit 0; fi
            shift
            while [ $# -gt 0 ]; do
              case "$1" in
                -X) method=$2; shift ;;
                --jq) jq=$2; shift ;;
                -f|-F) fields="$fields $2"; shift ;;
                --*) ;;
                *) path=$1 ;;
              esac
              shift
            done
            case "$method $path" in
              "GET "*"?per_page=100")
                case "$jq" in
                  *".draft == "*) tag=${jq#*tag_name == \\"}; tag=${tag%%\\"*}; draft=${jq#*.draft == }; draft=${draft%%)*}
                    while read -r i d t; do if [ "$d $t" = "$draft $tag" ]; then echo "$i"; fi; done < releases ;;
                  *) cat releases ;;
                esac ;;
              GET*) echo '{"tag_name": "x", "name": "", "body": "", "assets": []}' ;;
              POST*) echo "create$fields" >> calls; echo 99 ;;
              DELETE*|PATCH*) echo "$method ${path#repos/o/r/}$fields" >> calls ;;
            esac
            """;

    @TempDir Path folder;

    private record Result(int exitCode, String output) {
    }

    @BeforeEach
    void prepare() throws IOException {
        assumeTrue(Files.isRegularFile(Path.of("packaging/publish-release.sh")));
        var gh = folder.resolve("gh");
        Files.writeString(gh, GH);
        assertTrue(gh.toFile().setExecutable(true));
        releases();
    }

    @Test
    void aReleaseIsADraftUntilItsFilesAreOnIt() throws Exception {
        assertEquals(0, publish("latest", "false").exitCode());
        var calls = calls();
        assertTrue(calls.getFirst().startsWith("create") && calls.getFirst().contains("draft=true prerelease=false"), calls.getFirst());
        assertEquals(List.of("upload v3.0", "PATCH releases/99 draft=false make_latest=true"), calls.subList(1, 3));
    }

    @Test
    void onlyTheNewestReleaseTakesTheBadge() throws Exception {
        for (var kind : List.of("stable", "prerelease")) {
            assertEquals(0, publish(kind, "false").exitCode());
            assertTrue(calls().getLast().endsWith("make_latest=false"));
            assertEquals("prerelease".equals(kind), calls().get(calls().size() - 3).contains("prerelease=true"));
        }
    }

    @Test
    void aReleaseInstallsCannotUpdateToStaysADraft() throws Exception {
        var result = publish("latest", "true");
        assertNotEquals(0, result.exitCode());
        assertTrue(result.output().contains("stays an unpublished draft"), result.output());
        assertTrue(calls().stream().noneMatch(call -> call.startsWith("PATCH")), calls().toString());
    }

    @Test
    void aPublishedReleaseIsNotReplacedButALeftoverDraftIs() throws Exception {
        releases("5 true v3.0", "6 false v2.0");
        assertEquals(0, publish("latest", "false").exitCode());
        assertEquals("DELETE releases/5", calls().getFirst());

        releases("7 false v3.0");
        assertNotEquals(0, publish("latest", "false").exitCode());
        assertFalse(Files.exists(folder.resolve("calls")));
    }

    @Test
    void theOldestBuildsOfTheLineGo() throws Exception {
        releases("1 false v3.0.1", "2 false latest-snapshot", "3 false test-x-3.0.8", "4 false snapshot-3.0.9", "5 false snapshot-3.0.100",
                "6 false snapshot-2.9.99", "7 true snapshot-3.0.101", "8 false snapshot-x-3.0.1");
        assertEquals(0, run("packaging/prune-releases.sh", "snapshot-", "2").exitCode());
        assertEquals(List.of("DELETE releases/7", "DELETE releases/4", "DELETE git/refs/tags/snapshot-3.0.9"), calls());
    }

    @Test
    void aBranchOnlyClearsItsOwnBuilds() throws Exception {
        releases("1 false test-x-3.0.8", "2 false test-x-3.0.9", "3 false test-x-y-3.0.7", "4 false snapshot-3.0.5");
        assertEquals(0, run("packaging/prune-releases.sh", "test-x-", "1").exitCode());
        assertEquals(List.of("DELETE releases/1", "DELETE git/refs/tags/test-x-3.0.8"), calls());
    }

    @Test
    void nothingElseCanBePruned() throws Exception {
        releases("1 false v3.0.1", "2 false v3.0.2");
        for (var prefix : List.of("v", "", "test-", "latest-")) {
            assertNotEquals(0, run("packaging/prune-releases.sh", prefix, "1").exitCode(), prefix);
        }
        assertNotEquals(0, run("packaging/prune-releases.sh", "snapshot-", "0").exitCode());
        releases();
        assertEquals(0, run("packaging/prune-releases.sh", "snapshot-", "1").exitCode());
        assertFalse(Files.exists(folder.resolve("calls")));
    }

    private void releases(String... lines) throws IOException {
        Files.writeString(folder.resolve("releases"), StreamEx.of(lines).map(line -> line + "\n").joining());
        Files.deleteIfExists(folder.resolve("calls"));
    }

    private List<String> calls() throws IOException {
        return Files.readAllLines(folder.resolve("calls"));
    }

    private Result publish(String kind, String signed) throws Exception {
        return run("packaging/publish-release.sh", kind, signed, "v3.0", "v3.0", "notes.md", "PCPanel-3.0-setup.exe");
    }

    private Result run(String script, String... arguments) throws Exception {
        var builder = new ProcessBuilder(StreamEx.of("bash", script).append(arguments).toList()).redirectErrorStream(true);
        var env = builder.environment();
        env.put("PATH", folder + ":" + env.get("PATH"));
        env.put("FAKE_GH", folder.toString());
        env.put("GITHUB_REPOSITORY", "o/r");
        env.put("GITHUB_SHA", "abc");
        env.put("CHECK_PAUSE", "0");
        var process = builder.start();
        String output;
        try (var in = process.getInputStream()) {
            output = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
        assertTrue(process.waitFor(60, TimeUnit.SECONDS), script + " timed out");
        return new Result(process.exitValue(), output);
    }
}
