package com.getpcpanel.release;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Guards {@code packaging/strip-class-resources.sh}, which keeps class files out of the native image. */
class StripClassResourcesScriptTest {
    private static final Path METADATA = Path.of("src/main/resources/META-INF/native-image/reachability-metadata.json");

    @Test
    void onlyClassFilesGo(@TempDir Path dir) throws Exception {
        var bash = BashScript.findWorkingBash();
        assumeTrue(bash != null, "no working bash on this machine");
        assumeTrue(new ProcessBuilder(bash, "-c", "command -v jq").start().waitFor() == 0, "no jq on this machine");
        var file = dir.resolve("metadata.json");
        Files.writeString(file, """
                {"reflection": [{"type": "a.B"}], "resources": [{"glob": "java/lang/Object.class"}, {"glob": "META-INF/x.json"}, {"module": "java.base", "glob": "a/B.class"}, {"bundle": "msgs"}]}""");

        assertEquals("2", BashScript.run(bash, "packaging/strip-class-resources.sh", file.toString().replace('\\', '/')).get("stripped"));

        var left = Files.readString(file);
        assertFalse(left.contains(".class"), left);
        assertTrue(left.contains("META-INF/x.json") && left.contains("msgs") && left.contains("a.B"), left);
    }

    @Test
    void theCommittedMetadataHasNoClassFiles() throws Exception {
        assertFalse(Files.readString(METADATA).contains(".class\""), "run packaging/strip-class-resources.sh");
    }
}
