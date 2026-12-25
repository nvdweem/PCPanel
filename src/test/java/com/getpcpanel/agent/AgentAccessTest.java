package com.getpcpanel.agent;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class AgentAccessTest {
    @TempDir Path dir;
    private Path file;
    private AgentAccess access;

    @BeforeEach
    void setUp() throws IOException {
        file = dir.resolve(AgentAccess.FILE);
        Files.deleteIfExists(file);
        access = new AgentAccess(file);
    }

    @Test
    void isOffAndWithoutAKeyAtFirst() {
        assertFalse(access.enabled());
        assertFalse(access.hasKey());
        assertFalse(access.allows("Bearer "));
        assertFalse(access.allows(null));
    }

    @Test
    void takesItsKeyOnlyWhileSwitchedOn() {
        var key = access.newKey();
        assertFalse(access.allows("Bearer " + key));
        access.setEnabled(true);
        assertTrue(access.allows("Bearer " + key));
        assertTrue(access.allows("bearer " + key));
        assertFalse(access.allows(key));
        assertFalse(access.allows("Bearer " + key + "x"));
        assertFalse(access.allows("Bearer"));
        access.setEnabled(false);
        assertFalse(access.allows("Bearer " + key));
    }

    @Test
    void aNewKeyReplacesTheOldOneAndARevokedKeyIsGone() {
        access.setEnabled(true);
        var first = access.newKey();
        var second = access.newKey();
        assertNotEquals(first, second);
        assertFalse(access.allows("Bearer " + first));
        assertTrue(access.allows("Bearer " + second));
        access.revokeKey();
        assertFalse(access.allows("Bearer " + second));
    }

    @Test
    void survivesARestartWithoutStoringTheKeyItself() throws IOException {
        access.setEnabled(true);
        var key = access.newKey();
        assertFalse(Files.readString(file).contains(key));
        assertTrue(new AgentAccess(file).allows("Bearer " + key));
    }

    @Test
    void anAgentIsLetInForThisKeyOnly() {
        access.setEnabled(true);
        access.newKey();
        assertFalse(access.isLetIn("claude-code"));
        access.letIn("claude-code");
        assertTrue(access.isLetIn("claude-code"));
        assertFalse(access.isLetIn("other"));
        assertTrue(new AgentAccess(file).isLetIn("claude-code"));
        access.setEnabled(false);
        assertFalse(access.isLetIn("claude-code"));
        access.setEnabled(true);
        access.newKey();
        assertFalse(access.isLetIn("claude-code"));
        assertFalse(new AgentAccess(file).isLetIn("claude-code"));
        access.letIn("claude-code");
        access.remove("claude-code");
        assertFalse(access.isLetIn("claude-code"));
    }
}
