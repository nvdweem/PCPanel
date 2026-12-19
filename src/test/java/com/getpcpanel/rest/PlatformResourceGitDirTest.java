package com.getpcpanel.rest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PlatformResourceGitDirTest {
    @Test
    void aBuildStartedFromItsTargetFolderFindsItsWorktree(@TempDir Path root) throws Exception {
        var gitDir = Files.createDirectories(root.resolve("main/.git/worktrees/feature"));
        var worktree = Files.createDirectories(root.resolve("feature"));
        Files.writeString(worktree.resolve(".git"), "gitdir: " + gitDir + "\n");
        var target = Files.createDirectories(worktree.resolve("target"));

        assertEquals(gitDir, PlatformResource.findGitDir(target));
    }

    @Test
    void aRelativePointerIsReadFromTheWorktree(@TempDir Path root) throws Exception {
        Files.createDirectories(root.resolve("repo/.git/worktrees/w"));
        var worktree = Files.createDirectories(root.resolve("repo/w"));
        Files.writeString(worktree.resolve(".git"), "gitdir: ../.git/worktrees/w");

        assertEquals(root.resolve("repo/.git/worktrees/w").normalize(), PlatformResource.findGitDir(worktree));
    }

    @Test
    void outsideACheckoutThereIsNone(@TempDir Path root) {
        assertNull(PlatformResource.findGitDir(root));
    }
}
