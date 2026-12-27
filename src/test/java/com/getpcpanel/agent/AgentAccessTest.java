package com.getpcpanel.agent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;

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
        var token = access.letIn("Claude Code", "client", false, false);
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
        var first = access.letIn("Claude Code", "client", false, false);
        var second = access.letIn("Codex", "other", false, false);
        access.remove(access.authenticate("Bearer " + first).id());
        assertNull(access.authenticate("Bearer " + first));
        assertEquals("Codex", access.authenticate("Bearer " + second).name());
        assertNull(new AgentAccess(file).authenticate("Bearer " + first));
    }

    @Test
    void survivesARestartWithoutStoringTheTokenItself() throws IOException {
        access.setEnabled(true);
        var token = access.letIn("Claude Code", "client", false, false);
        assertFalse(Files.readString(file).contains(token));
        var again = new AgentAccess(file);
        assertEquals(access.agents(), again.agents());
        assertEquals("Claude Code", again.authenticate("Bearer " + token).name());
        assertEquals(access.clientSecret(), again.clientSecret());
    }

    @Test
    void readingValuesIsAskedOfNewAgentsAndStaysWithTheOnesLetInBefore() throws IOException {
        access.setEnabled(true);
        var token = access.letIn("Claude Code", "client", false, false);
        assertFalse(new AgentAccess(file).agentOf(token).readValues());

        Files.writeString(file, Files.readString(file).replaceAll("(?m)^agent\\.0\\.readValues=.*$", ""));
        assertTrue(new AgentAccess(file).agentOf(token).readValues());
    }

    @Test
    void anAgentIsConnectedWhileItListensOrDidSomethingAMomentAgo() {
        access.setEnabled(true);
        var token = access.letIn("Claude Code", "client", false, false);
        assertFalse(access.connected());
        var agent = access.authenticate("Bearer " + token);
        var later = Instant.now().plus(AgentAccess.STILL_THERE).plusSeconds(1);
        assertTrue(access.connected());
        assertFalse(access.connected(later));

        access.opened(agent);
        access.opened(agent);
        access.closed(agent);
        assertTrue(access.connected(later));
        access.closed(agent);
        assertFalse(access.connected(later));

        access.opened(agent);
        access.setEnabled(false);
        assertFalse(access.connected());
        access.setEnabled(true);
        access.remove(agent.id());
        assertFalse(access.connected());
    }

    @Test
    void runningActionsIsOffUntilTheUserSwitchesItOnAndIsKept() {
        access.setEnabled(true);
        var token = access.letIn("Claude Code", "client", false, false);
        assertFalse(access.agentOf(token).runActions());

        access.setPermissions(access.agents().getFirst().id(), true, false);

        assertTrue(access.agentOf(token).runActions());
        assertTrue(new AgentAccess(file).agents().getFirst().runActions(), "also after a restart");
    }
}
