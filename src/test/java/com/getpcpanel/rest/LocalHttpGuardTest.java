package com.getpcpanel.rest;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.Test;

class LocalHttpGuardTest {
    private static final Set<Integer> OWN_PORT = Set.of(7654);

    // ── Host header: must name a loopback host (defeats DNS rebinding) ──
    @Test
    void loopbackHostsAreAllowed() {
        assertTrue(LocalHttpGuard.hostAllowed("127.0.0.1:7654"));
        assertTrue(LocalHttpGuard.hostAllowed("localhost:7654"));
        assertTrue(LocalHttpGuard.hostAllowed("127.0.0.1"));
        assertTrue(LocalHttpGuard.hostAllowed("[::1]:7654"));
        assertTrue(LocalHttpGuard.hostAllowed("[::1]"));
    }

    @Test
    void foreignOrMissingHostIsRejected() {
        assertFalse(LocalHttpGuard.hostAllowed("evil.com"), "DNS-rebinding Host must be rejected");
        assertFalse(LocalHttpGuard.hostAllowed("evil.com:7654"));
        assertFalse(LocalHttpGuard.hostAllowed("127.0.0.1.evil.com"));
        assertFalse(LocalHttpGuard.hostAllowed(null));
        assertFalse(LocalHttpGuard.hostAllowed(""));
    }

    // ── Origin header: present-and-foreign is rejected; absent is allowed (Host is the backstop) ──
    @Test
    void onlyTheServersOwnOriginIsAllowed() {
        assertTrue(LocalHttpGuard.originAllowed("http://127.0.0.1:7654", OWN_PORT));
        assertTrue(LocalHttpGuard.originAllowed("http://localhost:7654", OWN_PORT));
        assertTrue(LocalHttpGuard.originAllowed("http://[::1]:7654", OWN_PORT));
        assertFalse(LocalHttpGuard.originAllowed("http://localhost:8099", OWN_PORT), "another local web server's page gets the UI's cookie too");
        assertFalse(LocalHttpGuard.originAllowed("http://127.0.0.1:4200", OWN_PORT));
        assertFalse(LocalHttpGuard.originAllowed("http://localhost", OWN_PORT));
        assertFalse(LocalHttpGuard.originAllowed("https://localhost:7654", OWN_PORT));
        assertFalse(LocalHttpGuard.originAllowed("vscode-webview://localhost:7654", OWN_PORT));
    }

    @Test
    void theDefaultPortIsLeftOutOfAnOrigin() {
        assertTrue(LocalHttpGuard.originAllowed("http://localhost", Set.of(80)));
    }

    @Test
    void extraPortsAreAllowedAsConfigured() {
        var guard = new LocalHttpGuard();
        guard.port = 7654;
        guard.extraOriginPorts = Optional.empty();
        assertTrue(guard.allowed("localhost:7654", null));
        assertTrue(guard.allowed("localhost:7654", "http://localhost:7654"));
        assertFalse(guard.allowed("localhost:7654", "http://localhost:4200"));
        assertFalse(guard.allowed("evil.com:7654", null));
        guard.extraOriginPorts = Optional.of(Set.of(4200));
        assertTrue(guard.allowed("localhost:7654", "http://localhost:4200"), "the Angular dev server in dev mode");
        assertTrue(guard.allowed("localhost:7654", "http://localhost:7654"));
    }

    @Test
    void absentOriginIsAllowed() {
        assertTrue(LocalHttpGuard.originAllowed(null, OWN_PORT), "non-browser clients omit Origin");
        assertTrue(LocalHttpGuard.originAllowed("", OWN_PORT));
    }

    @Test
    void foreignOrOpaqueOriginIsRejected() {
        assertFalse(LocalHttpGuard.originAllowed("http://evil.com", OWN_PORT), "cross-site fetch/WS must be rejected");
        assertFalse(LocalHttpGuard.originAllowed("https://evil.com:7654", OWN_PORT));
        assertFalse(LocalHttpGuard.originAllowed("http://127.0.0.1.evil.com", OWN_PORT));
        assertFalse(LocalHttpGuard.originAllowed("null", OWN_PORT), "opaque origin (sandboxed iframe/file/data) is not our UI");
        assertFalse(LocalHttpGuard.originAllowed("not a url", OWN_PORT));
    }
}
