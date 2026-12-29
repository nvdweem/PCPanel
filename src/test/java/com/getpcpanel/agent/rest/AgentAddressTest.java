package com.getpcpanel.agent.rest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class AgentAddressTest {
    private AgentAddress address;

    @BeforeEach
    void setUp() {
        address = new AgentAddress();
        address.port = 7654;
    }

    @Test
    void anAgentIsToldTheNameItUses() {
        assertEquals("http://localhost:7654", address.base("localhost:7654"));
        assertEquals("http://localhost:7654", address.base("LOCALHOST:7654"));
        assertEquals("http://[::1]:7654", address.base("[::1]:7654"));
        assertEquals("http://127.0.0.1:7654", address.base("127.0.0.1:7654"));
    }

    @Test
    void anotherHostIsNotRepeated() {
        for (var host : new String[] { null, "", "evil.example", "localhost.evil.example:7654", "localhost:7654/x", "localhost@evil.example" }) {
            assertEquals("http://127.0.0.1:7654", address.base(host), host);
            assertFalse(AgentAddress.isOtherName(host), host);
        }
    }

    @Test
    void theLoginPageMovesOnlyFromOtherNames() {
        assertTrue(AgentAddress.isOtherName("localhost:7654"));
        assertTrue(AgentAddress.isOtherName("[::1]:7654"));
        assertFalse(AgentAddress.isOtherName("127.0.0.1:7654"));
    }

    @Test
    void theSameAddressByAnotherName() {
        assertTrue(AgentAddress.same("http://localhost:7654/mcp", address.mcp()));
        assertTrue(AgentAddress.same("http://127.0.0.1:7654/mcp", address.mcp()));
        assertTrue(AgentAddress.same("HTTP://[::1]:7654/mcp", address.mcp()));
        assertFalse(AgentAddress.same("http://localhost:7654", address.mcp()));
        assertFalse(AgentAddress.same("http://localhost.evil.example:7654/mcp", address.mcp()));
        assertFalse(AgentAddress.same(null, address.mcp()));
    }
}
