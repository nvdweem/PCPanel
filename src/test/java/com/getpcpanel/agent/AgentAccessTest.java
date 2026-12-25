package com.getpcpanel.agent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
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
    void isOffAndLetsNobodyInAtFirst() {
        assertFalse(access.enabled());
        assertTrue(access.agents().isEmpty());
        assertNull(access.authenticate(null));
        assertNull(access.authenticate("Bearer "));
    }

    @Test
    void knowsAnAgentByItsTokenOnlyWhileSwitchedOn() {
        var token = access.letIn("Claude Code", "client", false);
        assertNull(access.authenticate("Bearer " + token));
        access.setEnabled(true);
        assertEquals("Claude Code", access.authenticate("Bearer " + token).name());
        assertEquals("Claude Code", access.authenticate("bearer " + token).name());
        assertNull(access.authenticate(token));
        assertNull(access.authenticate("Bearer " + token + "x"));
        access.setEnabled(false);
        assertNull(access.authenticate("Bearer " + token));
    }

    @Test
    void removingAnAgentLeavesTheOthers() {
        access.setEnabled(true);
        var first = access.letIn("Claude Code", "client", false);
        var second = access.letIn("Codex", "other", false);
        access.remove(access.authenticate("Bearer " + first).id());
        assertNull(access.authenticate("Bearer " + first));
        assertEquals("Codex", access.authenticate("Bearer " + second).name());
        assertNull(new AgentAccess(file).authenticate("Bearer " + first));
    }

    @Test
    void survivesARestartWithoutStoringTheTokenItself() throws IOException {
        access.setEnabled(true);
        var token = access.letIn("Claude Code", "client", false);
        assertFalse(Files.readString(file).contains(token));
        var again = new AgentAccess(file);
        assertEquals(access.agents(), again.agents());
        assertEquals("Claude Code", again.authenticate("Bearer " + token).name());
        assertEquals(access.clientSecret(), again.clientSecret());
    }

    @Test
    void runningActionsIsOffUntilTheUserSwitchesItOnAndIsKept() {
        access.setEnabled(true);
        var token = access.letIn("Claude Code", "client", false);
        assertFalse(access.agentOf(token).runActions());

        access.setRunActions(access.agents().getFirst().id(), true);

        assertTrue(access.agentOf(token).runActions());
        assertTrue(new AgentAccess(file).agents().getFirst().runActions(), "also after a restart");
    }
}
