package com.getpcpanel.agent;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import javax.annotation.Nullable;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import org.apache.commons.lang3.StringUtils;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * The OAuth 2.1 login agents go through, as the MCP specification has it: the agent registers itself, opens
 * {@code /oauth/authorize} in the browser, the user allows it, and it swaps the code it gets for an access token. Agents
 * are public clients, so a code is only good together with the PKCE verifier of the agent that asked. A token lasts until
 * the user removes the agent.
 *
 * <p>A client id holds the registration itself, signed. An agent keeps its id for good, also while it isn't let in, and
 * can't tell when one is no longer known, so nothing has to be remembered for it.
 */
@ApplicationScoped
public class AgentOAuth {
    static final Duration LOGIN_TIME = Duration.ofMinutes(10);
    static final Duration CODE_TIME = Duration.ofMinutes(1);
    private static final int MAX_NAME = 60;
    private static final int MAX_REDIRECTS = 10;
    private static final int MAX_LOGINS = 50;
    private static final int MAX_URI = 500;
    private static final Set<String> LOOPBACK = Set.of("localhost", "127.0.0.1", "[::1]");
    /** Web pages that only pass the code on to an editor on this computer. */
    private static final Set<String> EDITOR_PAGES = Set.of("https://vscode.dev/redirect", "https://insiders.vscode.dev/redirect", "https://www.cursor.com/agents/mcp/oauth/callback");
    private static final Set<String> NO_APP_SCHEMES = Set.of("http", "https", "javascript", "data", "file", "blob", "about", "vbscript", "view-source", "ws", "wss", "ftp");

    /** What an agent registered. */
    public record Client(String name, List<String> redirects) {
    }

    public enum State {
        waiting, allowed, refused
    }

    /** One login: the page the user sees follows it by {@code id}, the user answers it as {@code request}. */
    public static final class Login {
        final String id = AgentAccess.secret();
        final String clientId;
        final String name;
        final String redirect;
        final String challenge;
        @Nullable final String state;
        final Instant until;
        String request = "";
        State outcome = State.waiting;
        boolean shown;
        boolean runActions;
        boolean readValues;
        @Nullable String code;
        @Nullable Instant codeUntil;

        private Login(String clientId, String name, String redirect, String challenge, @Nullable String state, Instant until) {
            this.clientId = clientId;
            this.name = name;
            this.redirect = redirect;
            this.challenge = challenge;
            this.state = state;
            this.until = until;
        }

        public String id() {
            return id;
        }

        public String name() {
            return name;
        }

        public String request() {
            return request;
        }
    }

    /** A request the specification has an error code for. */
    public static class OAuthException extends RuntimeException {
        private final String error;

        public OAuthException(String error, String message) {
            super(message);
            this.error = error;
        }

        public String error() {
            return error;
        }
    }

    private final AgentAccess access;
    private final AgentRequests requests;
    private final ObjectMapper mapper;
    private final Map<String, Login> logins = new LinkedHashMap<>();

    @Inject
    public AgentOAuth(AgentAccess access, AgentRequests requests, ObjectMapper mapper) {
        this.access = access;
        this.requests = requests;
        this.mapper = mapper;
    }

    // ── Registration ──────────────────────────────────────────────────────────

    /** Registers an agent; answers its client id, a new one every time, so that it tells agents with the same name apart. */
    public String register(@Nullable String name, @Nullable List<String> redirects) {
        if (redirects == null || redirects.isEmpty() || redirects.size() > MAX_REDIRECTS) {
            throw new OAuthException("invalid_redirect_uri", "Give 1 to " + MAX_REDIRECTS + " redirect_uris");
        }
        for (var redirect : redirects) {
            if (!isOnThisComputer(redirect)) {
                throw new OAuthException("invalid_redirect_uri", "Only an agent on this computer can connect, so not " + StringUtils.left(redirect, 100));
            }
        }
        var node = mapper.createObjectNode().put("n", tidy(name)).put("i", UUID.randomUUID().toString());
        redirects.forEach(node.putArray("r")::add);
        var body = base64(json(node).getBytes(StandardCharsets.UTF_8));
        return body + "." + sign(body);
    }

    /** The registration in {@code clientId}; null when it isn't one of ours. */
    @Nullable
    Client client(@Nullable String clientId) {
        var parts = StringUtils.defaultString(clientId).split("\\.");
        if (parts.length != 2 || !same(sign(parts[0]), parts[1])) {
            return null;
        }
        try {
            var node = mapper.readTree(Base64.getUrlDecoder().decode(parts[0]));
            var redirects = new ArrayList<String>();
            node.path("r").forEach(r -> redirects.add(r.asString("")));
            return new Client(node.path("n").asString(""), redirects);
        } catch (JacksonException | IllegalArgumentException e) {
            return null;
        }
    }

    /** The agent's name as the user sees it: one line of ordinary characters. */
    static String tidy(@Nullable String given) {
        var tidy = StringUtils.defaultString(given).replaceAll("[^\\p{L}\\p{N}\\p{P} ]+", " ").replaceAll("\\s+", " ").strip();
        return tidy.isEmpty() ? "Unnamed agent" : StringUtils.left(tidy, MAX_NAME);
    }

    /** Whether a code sent to {@code redirect} stays on this computer: a loopback address or an app's own scheme. */
    static boolean isOnThisComputer(@Nullable String redirect) {
        if (redirect == null || redirect.length() > MAX_URI) {
            return false;
        }
        if (EDITOR_PAGES.contains(redirect)) {
            return true;
        }
        try {
            var uri = URI.create(redirect);
            if (uri.getScheme() == null || uri.getFragment() != null) {
                return false;
            }
            var scheme = uri.getScheme().toLowerCase(Locale.ROOT);
            return "http".equals(scheme) ? uri.getUserInfo() == null && uri.getHost() != null && LOOPBACK.contains(uri.getHost().toLowerCase(Locale.ROOT))
                    : !NO_APP_SCHEMES.contains(scheme);
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    /** An agent listens on another port every time, so the port of a loopback address doesn't count (RFC 8252). */
    private static boolean isRegistered(Client client, String redirect) {
        return client.redirects().stream().anyMatch(r -> r.equals(redirect) || (isLoopback(r) && isLoopback(redirect) && withoutPort(r).equals(withoutPort(redirect))));
    }

    private static boolean isLoopback(String redirect) {
        return redirect.toLowerCase(Locale.ROOT).startsWith("http://") && isOnThisComputer(redirect);
    }

    private static String withoutPort(String redirect) {
        var uri = URI.create(redirect);
        return uri.getHost() + uri.getRawPath() + "?" + StringUtils.defaultString(uri.getRawQuery());
    }

    // ── Logging in ────────────────────────────────────────────────────────────

    /** Starts a login and asks the user; opening the same link again follows the login it started. */
    public Login begin(@Nullable String clientId, @Nullable String redirect, @Nullable String responseType, @Nullable String challenge,
            @Nullable String method, @Nullable String state) {
        if (!access.enabled()) {
            throw new OAuthException("access_denied", "Switch on Settings > Agents (MCP) in PCPanel, then connect again.");
        }
        var client = client(clientId);
        if (client == null) {
            throw new OAuthException("invalid_client", "PCPanel does not know this agent. Remove PCPanel from it, add it again and connect.");
        }
        if (redirect == null || !isOnThisComputer(redirect) || !isRegistered(client, redirect)) {
            throw new OAuthException("invalid_request", "The agent wants its answer at an address it did not register.");
        }
        if (!"code".equals(responseType) || StringUtils.isBlank(challenge) || !"S256".equals(method)) {
            throw new OAuthException("invalid_request", "The agent uses a way to log in PCPanel does not support.");
        }
        Login login;
        synchronized (this) {
            var now = Instant.now();
            logins.values().removeIf(l -> l.until.isBefore(now));
            for (var open : logins.values()) {
                if (open.clientId.equals(clientId) && open.challenge.equals(challenge) && open.redirect.equals(redirect)) {
                    return open;
                }
            }
            if (logins.size() >= MAX_LOGINS) {
                throw new OAuthException("temporarily_unavailable", "Too many agents are connecting. Try again in a few minutes.");
            }
            login = new Login(clientId, client.name(), redirect, challenge, state, now.plus(LOGIN_TIME));
            logins.put(login.id, login);
        }
        var started = login;
        try {
            login.request = requests.connect(login.name, answer -> answered(started, answer));
        } catch (AgentException e) {
            synchronized (this) {
                logins.remove(login.id);
            }
            throw new OAuthException("temporarily_unavailable", e.getMessage());
        }
        CompletableFuture.delayedExecutor(LOGIN_TIME.toSeconds(), TimeUnit.SECONDS).execute(() -> end(started));
        return login;
    }

    /** Whether to bring up PCPanel for {@code login}: once, so opening its link over and over doesn't keep doing it. */
    public synchronized boolean showOnce(Login login) {
        var first = !login.shown && login.outcome == State.waiting;
        login.shown = true;
        return first;
    }

    /** Ends a login that took too long, with its question to the user. */
    void end(Login login) {
        synchronized (this) {
            logins.remove(login.id);
        }
        requests.withdraw(login.request);
    }

    private synchronized void answered(Login login, AgentRequests.Answer answer) {
        login.runActions = answer.runActions();
        login.readValues = answer.readValues();
        login.outcome = answer.allow() ? State.allowed : State.refused;
        if (answer.allow()) {
            login.code = AgentAccess.secret();
            login.codeUntil = Instant.now().plus(CODE_TIME);
        }
    }

    /** How login {@code id} stands; null when it is over. */
    @Nullable
    public synchronized State state(String id) {
        var login = logins.get(id);
        return login == null || login.until.isBefore(Instant.now()) ? null : login.outcome;
    }

    /** Where the browser goes once the user answered login {@code id}, with the code or the refusal; null before that. */
    @Nullable
    public synchronized String destination(String id) {
        var login = logins.get(id);
        if (login == null || login.outcome == State.waiting) {
            return null;
        }
        var result = login.outcome == State.allowed ? "code=" + login.code : "error=access_denied";
        return login.redirect + (login.redirect.contains("?") ? "&" : "?") + result
                + (login.state == null ? "" : "&state=" + URLEncoder.encode(login.state, StandardCharsets.UTF_8));
    }

    /** Swaps a code for the agent's access token. A code works once. */
    public synchronized String redeem(@Nullable String clientId, @Nullable String code, @Nullable String redirect, @Nullable String verifier) {
        var login = code == null ? null : logins.values().stream().filter(l -> l.code != null && same(l.code, code)).findFirst().orElse(null);
        if (login == null) {
            throw new OAuthException("invalid_grant", "This code is not valid (any more)");
        }
        logins.remove(login.id);
        if (login.codeUntil.isBefore(Instant.now()) || !login.clientId.equals(clientId) || !login.redirect.equals(redirect)
                || verifier == null || !same(challengeOf(verifier), login.challenge) || !access.enabled()) {
            throw new OAuthException("invalid_grant", "This code is not valid (any more)");
        }
        return access.letIn(login.name, login.clientId, login.runActions, login.readValues);
    }

    /** Takes back the access of the agent holding {@code token}, for one that logs out. */
    public void revoke(@Nullable String token) {
        var agent = token == null ? null : access.agentOf(token);
        if (agent != null) {
            access.remove(agent.id());
        }
    }

    /** Ends every login, for when agents are switched off. */
    public synchronized void stop() {
        logins.clear();
    }

    // ── Signing ───────────────────────────────────────────────────────────────

    static String challengeOf(String verifier) {
        try {
            return base64(MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(StandardCharsets.US_ASCII)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    private String sign(String body) {
        try {
            var mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(access.clientSecret().getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return base64(mac.doFinal(body.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    private String json(ObjectNode node) {
        try {
            return mapper.writeValueAsString(node);
        } catch (JacksonException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String base64(byte[] bytes) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static boolean same(String a, String b) {
        return MessageDigest.isEqual(a.getBytes(StandardCharsets.UTF_8), b.getBytes(StandardCharsets.UTF_8));
    }
}
