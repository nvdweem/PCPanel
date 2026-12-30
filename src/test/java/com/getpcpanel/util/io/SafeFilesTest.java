package com.getpcpanel.util.io;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

class SafeFilesTest {
    @Test
    void replacesTheWholeFileAndLeavesNothingBeside(@TempDir Path dir) throws IOException {
        var file = dir.resolve("new").resolve("profiles.json");
        SafeFiles.replace(file, "a long first version", UTF_8);
        SafeFiles.replace(file, "short", UTF_8);

        assertEquals("short", Files.readString(file));
        assertArrayEquals(new String[] { "profiles.json" }, file.getParent().toFile().list());
    }

    /** The new text can't be written, as on a full disk: the file is still the previous one. */
    @Test
    void aFailedWriteLeavesThePreviousFile(@TempDir Path dir) throws IOException {
        var file = dir.resolve("profiles.json");
        Files.writeString(file, "previous");
        Files.createDirectories(dir.resolve("profiles.json.tmp").resolve("in-the-way"));

        assertThrows(IOException.class, () -> SafeFiles.replace(file, "next", UTF_8));
        assertEquals("previous", Files.readString(file));
    }

    @Test
    @DisabledOnOs(OS.WINDOWS) // a link needs administrator rights there
    void aLinkedFileStaysALink(@TempDir Path dir) throws IOException {
        var target = Files.writeString(dir.resolve("dotfiles.json"), "previous");
        var link = Files.createSymbolicLink(dir.resolve("profiles.json"), target);

        SafeFiles.replace(link, "next", UTF_8);

        assertTrue(Files.isSymbolicLink(link));
        assertEquals("next", Files.readString(target));
    }
}
