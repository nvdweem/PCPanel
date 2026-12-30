package com.getpcpanel.release;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

/**
 * Guards {@code packaging/ci-channel.sh}, the single place CI decides which release a build is published as. Every build
 * has a tag of its own, and only the newest release and the development line's builds reach installs that update.
 *
 * <p>The newest-tag lookup is passed in rather than read from git, so the assertions do not depend on
 * which tags happen to exist in the checkout (a shallow CI clone has none).
 */
class CiChannelScriptTest {
    private static final String SCRIPT = "packaging/ci-channel.sh";

    private static String bash;

    @TempDir Path folder;

    @BeforeAll
    static void locateScript() {
        assumeTrue(Files.isRegularFile(Path.of(SCRIPT)), "packaging/ci-channel.sh not found");
        bash = BashScript.findWorkingBash();
        assumeTrue(bash != null, "no working bash on this machine");
    }

    private static Map<String, String> run(String ref, String newestTag) throws Exception {
        return BashScript.run(bash, SCRIPT, ref, newestTag, "77");
    }

    @Test
    void theNewestReleaseClaimsTheBadge() throws Exception {
        var out = run("refs/tags/v2.0.88", "v2.0.88");
        assertEquals("true", out.get("isRelease"));
        assertEquals("true", out.get("isNewest"));
        assertEquals("v2.0.88", out.get("tag"));
        assertEquals("", out.get("tagPrefix"), "a release is never cleaned up");
        assertEquals("latest", out.get("zsyncTag"));
        assertEquals("true", out.get("mirrorToSnapshot"), "a release must reach the Flatpak's snapshot installs too");
        assertEquals("true", out.get("feedsSharedChannel"));
    }

    /** A maintenance patch cut after a newer line shipped (2.0.86 once 2.1 is out) must not pull anyone back onto the older line. */
    @Test
    void anOlderLinesPatchClaimsNothing() throws Exception {
        var out = run("refs/tags/v2.0.86", "v2.1.0");
        assertEquals("true", out.get("isRelease"));
        assertEquals("false", out.get("isNewest"), "it must not take the Latest badge from the newer line");
        assertEquals("v2.0.86", out.get("tag"));
        assertEquals("v2.0.86", out.get("zsyncTag"));
        assertEquals("false", out.get("mirrorToSnapshot"));
        assertEquals("false", out.get("feedsSharedChannel"));
    }

    /** The development line is whichever of main / releases/** is being built. */
    @Test
    void eachBuildOfTheDevelopmentLineHasATagOfItsOwn() throws Exception {
        for (var ref : new String[] { "refs/heads/main", "refs/heads/releases/2.0" }) {
            var out = run(ref, "v2.0.88");
            assertEquals("false", out.get("isRelease"));
            assertTrue(out.get("tag").matches("snapshot-\\d+(\\.\\d+)+\\.77"), out.get("tag"));
            assertEquals("snapshot-", out.get("tagPrefix"));
            assertEquals(out.get("tag"), out.get("zsyncTag"));
            assertEquals("false", out.get("mirrorToSnapshot"));
            assertEquals("true", out.get("feedsSharedChannel"));
        }
    }

    /** Also not one that is named after the development line's tags. */
    @Test
    void aBranchBuildNeverLooksLikeAnUpdate() throws Exception {
        for (var branch : new String[] { "copilot/some-feature", "snapshot-3.0", "v9" }) {
            var out = run("refs/heads/" + branch, "v2.0.88");
            assertTrue(out.get("tag").matches("test-" + branch.replace('/', '-') + "-\\d+(\\.\\d+)+\\.77"), out.get("tag"));
            assertEquals("test-" + branch.replace('/', '-') + "-", out.get("tagPrefix"));
            assertEquals("false", out.get("feedsSharedChannel"));
        }
    }

    /** Else publishing a development build would start a stable build of it. */
    @Test
    void theTagOfADevelopmentBuildIsNotARelease() throws Exception {
        assertEquals("false", run("refs/tags/snapshot-3.0.77", "v2.0.88").get("isRelease"));
    }

    /** A branch name can hold spaces, quotes and shell syntax; the tag made of it can't, and nothing in it is run. */
    @Test
    @DisabledOnOs(value = OS.WINDOWS, disabledReason = "Java refuses such quotes in an argument there")
    void aHostileBranchNameGivesAPlainTag() throws Exception {
        for (var ref : HostileRefs.of("refs/heads/feature", marker())) {
            var out = run(ref, "v2.0.88");
            assertTrue(out.get("tag").matches("test-feature[A-Za-z0-9._-]*"), out.get("tag"));
            assertEquals(out.get("tag"), out.get("zsyncTag"));
            assertEquals("false", out.get("feedsSharedChannel"));
        }
        assertFalse(Files.exists(marker()), "part of a branch name was run");
    }

    @Test
    @DisabledOnOs(value = OS.WINDOWS, disabledReason = "Java refuses such quotes in an argument there")
    void aTagThatIsNoPlainVersionFailsWithoutRunningAnything() throws Exception {
        for (var ref : HostileRefs.of("refs/tags/v3.0", marker())) {
            var result = BashScript.execute(bash, SCRIPT, ref, "v3.0");
            assertNotEquals(0, result.exitCode(), ref);
            assertFalse(result.output().contains("isRelease="), result.output());
        }
        assertFalse(Files.exists(marker()), "part of a tag name was run");
    }

    private Path marker() {
        return folder.resolve("ran");
    }
}
