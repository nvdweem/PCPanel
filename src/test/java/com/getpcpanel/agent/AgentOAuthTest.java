package com.getpcpanel.agent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Pattern;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.getpcpanel.agent.AgentOAuth.Login;
import com.getpcpanel.agent.AgentOAuth.OAuthException;

import jakarta.enterprise.event.Event;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

class AgentOAuthTest {
    private static final String REDIRECT = "http://localhost:3118/callback";
    private static final String VERIFIER = "dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk";
    @TempDir Path dir;
    private AgentAccess access;
    private AgentRequests requests;
    private AgentOAuth oauth;
    private String client;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() throws IOException {
        var file = dir.resolve(AgentAccess.FILE);
        Files.deleteIfExists(file);
        access = new AgentAccess(file);
        access.setEnabled(true);
        requests = new AgentRequests(mock(Event.class));
        oauth = new AgentOAuth(access, requests, JsonMapper.builderWithJackson2Defaults().build());
        client = oauth.register("Claude Code", List.of(REDIRECT));
    }

    private Login begin(String redirect) {
        return oauth.begin(client, redirect, "code", AgentOAuth.challengeOf(VERIFIER), "S256", "s t&x");
    }

    private String allowed(Login login) {
        requests.answer(login.request(), new AgentRequests.Answer(true, false, false, false));
        var code = Pattern.compile("[?&]code=([^&]+)").matcher(oauth.destination(login.id()));
        assertTrue(code.find());
        return code.group(1);
    }

    @Test
    void theUserLetsAnAgentIn() {
        var login = begin(REDIRECT);
        assertEquals("Claude Code", requests.waiting().getFirst().agent());
        assertEquals(AgentOAuth.State.waiting, oauth.state(login.id()));
        assertNull(oauth.destination(login.id()));
        assertTrue(access.agents().isEmpty());

        var code = allowed(login);
        assertTrue(oauth.destination(login.id()).startsWith(REDIRECT + "?code="));
        assertTrue(oauth.destination(login.id()).endsWith("&state=s+t%26x"));
        assertTrue(access.agents().isEmpty());

        var token = oauth.redeem(client, code, REDIRECT, VERIFIER);
        assertEquals("Claude Code", access.authenticate("Bearer " + token).name());
    }

    @Test
    void aRefusedAgentGetsNoCode() {
        var login = begin(REDIRECT);
        requests.answer(login.request(), new AgentRequests.Answer(false, false, false, false));
        assertEquals(REDIRECT + "?error=access_denied&state=s+t%26x", oauth.destination(login.id()));
        assertEquals(AgentOAuth.State.refused, oauth.state(login.id()));
    }

    @Test
    void aCodeWorksOnceAndOnlyForWhoAskedForIt() {
        var used = allowed(begin(REDIRECT));
        oauth.redeem(client, used, REDIRECT, VERIFIER);
        assertThrows(OAuthException.class, () -> oauth.redeem(client, used, REDIRECT, VERIFIER));

        var other = oauth.register("Other", List.of(REDIRECT));
        assertGrantRefused(client, REDIRECT, VERIFIER + "x");
        assertGrantRefused(client, REDIRECT, null);
        assertGrantRefused(other, REDIRECT, VERIFIER);
        assertGrantRefused(client, REDIRECT + "x", VERIFIER);
        assertEquals(1, access.agents().size());
    }

    private void assertGrantRefused(String asClient, String redirect, String verifier) {
        var code = allowed(begin(REDIRECT));
        assertThrows(OAuthException.class, () -> oauth.redeem(asClient, code, redirect, verifier));
    }

    @Test
    void loggingInAgainReplacesTheAgentButNotAnotherProfileOfIt() {
        var profile = oauth.register("Claude Code", List.of(REDIRECT));
        var otherLogin = oauth.begin(profile, REDIRECT, "code", AgentOAuth.challengeOf(VERIFIER), "S256", null);
        var other = oauth.redeem(profile, allowed(otherLogin), REDIRECT, VERIFIER);
        var first = oauth.redeem(client, allowed(begin(REDIRECT)), REDIRECT, VERIFIER);
        var again = begin(REDIRECT);
        var code = allowed(again);
        assertNotNull(access.authenticate("Bearer " + first));

        var second = oauth.redeem(client, code, REDIRECT, VERIFIER);
        assertNull(access.authenticate("Bearer " + first));
        assertNotNull(access.authenticate("Bearer " + second));
        assertNotNull(access.authenticate("Bearer " + other));
        assertEquals(2, access.agents().size());
    }

    @Test
    void openingTheLinkAgainFollowsTheSameLogin() {
        var login = begin(REDIRECT);
        assertSame(login, begin(REDIRECT));
        assertEquals(1, requests.waiting().size());
    }

    @Test
    void takesOnlyAddressesOnThisComputer() {
        for (var ok : List.of(REDIRECT, "http://127.0.0.1/callback", "http://[::1]:9/x", "cursor://anysphere.cursor-mcp/oauth/callback", "https://vscode.dev/redirect")) {
            assertTrue(AgentOAuth.isOnThisComputer(ok), ok);
        }
        for (var bad : List.of("https://evil.example/cb", "http://evil.example/cb", "http://localhost.evil.example/", "http://localhost@evil.example/", "http://user@localhost/",
                "javascript:alert(1)", "JavaScript:alert(1)", "data:text/html,x", "file:///etc/passwd", "/relative", "", "http://localhost/#x", "https://vscode.dev/redirect?x")) {
            assertFalse(AgentOAuth.isOnThisComputer(bad), bad);
            assertThrows(OAuthException.class, () -> oauth.register("x", List.of(bad)), bad);
        }
    }

    @Test
    void theAnswerGoesToARegisteredAddressOnAnyPort() {
        assertNotNull(begin("http://localhost:4000/callback"));
        assertThrows(OAuthException.class, () -> begin("http://localhost:3118/other"));
        assertThrows(OAuthException.class, () -> begin("http://127.0.0.1:3118/callback"));
        assertThrows(OAuthException.class, () -> begin("cursor://callback"));
    }

    @Test
    void aClientIdCannotBeMadeUpAndOutlivesARestart() {
        assertNull(oauth.client(client + "x"));
        assertNull(oauth.client("x." + client));
        assertNull(oauth.client(null));
        assertThrows(OAuthException.class, () -> oauth.begin("made-up", REDIRECT, "code", "c", "S256", null));
        var restarted = new AgentOAuth(new AgentAccess(dir.resolve(AgentAccess.FILE)), requests, JsonMapper.builderWithJackson2Defaults().build());
        assertEquals("Claude Code", restarted.client(client).name());
    }

    @Test
    void bringsUpPcPanelOncePerLogin() {
        assertTrue(oauth.showOnce(begin(REDIRECT)));
        assertFalse(oauth.showOnce(begin(REDIRECT)));
        assertTrue(oauth.showOnce(begin("http://localhost:4000/callback")));
    }

    @Test
    void aLoginThatTakesTooLongIsOver() {
        var login = begin(REDIRECT);
        oauth.end(login);
        assertNull(oauth.state(login.id()));
        assertTrue(requests.waiting().isEmpty());
    }

    @Test
    void needsPkce() {
        assertThrows(OAuthException.class, () -> oauth.begin(client, REDIRECT, "code", null, null, null));
        assertThrows(OAuthException.class, () -> oauth.begin(client, REDIRECT, "code", VERIFIER, "plain", null));
        assertThrows(OAuthException.class, () -> oauth.begin(client, REDIRECT, "token", VERIFIER, "S256", null));
    }

    @Test
    void switchingOffEndsALogin() {
        var code = allowed(begin(REDIRECT));
        access.setEnabled(false);
        assertThrows(OAuthException.class, () -> begin(REDIRECT));
        assertThrows(OAuthException.class, () -> oauth.redeem(client, code, REDIRECT, VERIFIER));
    }

    @Test
    void anAgentThatLogsOutLosesItsAccess() {
        var token = oauth.redeem(client, allowed(begin(REDIRECT)), REDIRECT, VERIFIER);
        oauth.revoke("made-up");
        assertEquals(1, access.agents().size());
        oauth.revoke(token);
        assertNull(access.authenticate("Bearer " + token));
    }

    @Test
    void theNameIsOneTidyLine() {
        assertEquals("Claude Code", AgentOAuth.tidy(" Claude\n\u202eCode\u0000 "));
        assertEquals("Unnamed agent", AgentOAuth.tidy("\n"));
        assertEquals(60, AgentOAuth.tidy("x".repeat(500)).length());
    }
}
