package com.getpcpanel.agent;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import javax.annotation.Nullable;

import org.apache.commons.lang3.StringUtils;

import com.getpcpanel.util.io.FileUtil;

import jakarta.annotation.PostConstruct;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import lombok.extern.log4j.Log4j2;

/**
 * Whether agents may configure the app through its MCP server, and the agents the user let in, each with an access token
 * of its own ({@link AgentOAuth} hands them out). Kept in a file of its own rather than in the save, because undo and
 * restoring a backup replace the whole save, which would bring back an agent that was removed. Only a hash of a token is
 * stored.
 */
@Log4j2
@ApplicationScoped
public class AgentAccess {
    static final String FILE = "agent-access.properties";
    private static final String AGENT = "agent.";
    private static final String SCHEME = "Bearer ";
    private static final int SECRET_BYTES = 32;

    /**
     * An agent the user let in; {@code runActions} when it may also run actions right away, without a control, and
     * {@code readValues} when it gets to see what values are now, such as what plays and who is on Discord.
     */
    public record Agent(String id, String name, Instant since, boolean runActions, boolean readValues) {
    }

    /** {@code clientHash} is of the registration the agent logged in with. */
    private record Granted(Agent agent, String clientHash, String tokenHash) {
    }

    @Inject FileUtil fileUtil;

    private Path file;
    /** How long after its last request an agent still counts as connected. */
    static final Duration STILL_THERE = Duration.ofMinutes(2);
    private boolean enabled;
    /** Signs the client ids {@link AgentOAuth} hands out. */
    private String clientSecret = secret();
    private final Map<String, Granted> agents = new LinkedHashMap<>();
    private final Map<String, Instant> lastUsed = new ConcurrentHashMap<>();
    /** How many requests of each agent are open now, a stream it listens to included. */
    private final Map<String, Integer> open = new ConcurrentHashMap<>();

    AgentAccess() {
    }

    /** For tests: keeps its state in {@code file}. */
    AgentAccess(Path file) {
        this.file = file;
        read();
    }

    @PostConstruct
    void init() {
        file = fileUtil.getFile(FILE).toPath();
        read();
    }

    public synchronized boolean enabled() {
        return enabled;
    }

    public synchronized void setEnabled(boolean enabled) {
        this.enabled = enabled;
        write();
        log.info("Agents may {} configure PCPanel", enabled ? "now" : "no longer");
    }

    synchronized String clientSecret() {
        return clientSecret;
    }

    /** The agents that were let in, oldest first. */
    public synchronized List<Agent> agents() {
        return agents.values().stream().map(Granted::agent).toList();
    }

    /** Whether an agent is there: it has a request open, or had one a moment ago, as not every agent keeps a stream open. */
    public boolean connected() {
        return connected(Instant.now());
    }

    boolean connected(Instant now) {
        return enabled() && agents().stream().map(Agent::id)
                                   .anyMatch(id -> open.containsKey(id) || lastUsed.containsKey(id) && lastUsed.get(id).isAfter(now.minus(STILL_THERE)));
    }

    /** Counts a request of {@code agent} as open until {@link #closed}. */
    public void opened(Agent agent) {
        open.merge(agent.id(), 1, Integer::sum);
    }

    public void closed(Agent agent) {
        open.computeIfPresent(agent.id(), (id, count) -> count > 1 ? count - 1 : null);
    }

    /** When the agent last did something since the app started; null when it did nothing. */
    @Nullable
    public Instant lastUsed(String id) {
        return lastUsed.get(id);
    }

    /**
     * Lets an agent in, and answers its access token. It takes the place of the one that logged in with the same
     * registration before: an agent logging in again, while another profile of it has a registration of its own.
     */
    synchronized String letIn(String name, String clientId, boolean runActions, boolean readValues) {
        var client = hash(clientId);
        agents.values().removeIf(granted -> granted.clientHash().equals(client));
        var token = secret();
        var agent = new Agent(UUID.randomUUID().toString(), name, Instant.now(), runActions, readValues);
        agents.put(agent.id(), new Granted(agent, client, hash(token)));
        write();
        log.info("Agent '{}' may configure PCPanel{}{}", name, runActions ? ", run actions" : "", readValues ? ", read values" : "");
        return token;
    }

    /** What agent {@code id} may do besides changing the setup; does nothing when there is none of that id. */
    public synchronized void setPermissions(String id, boolean runActions, boolean readValues) {
        var granted = agents.get(id);
        if (granted != null) {
            var agent = granted.agent();
            agents.put(id, new Granted(new Agent(id, agent.name(), agent.since(), runActions, readValues), granted.clientHash(), granted.tokenHash()));
            write();
            log.info("Agent '{}' may now {}run actions and {}read values", agent.name(), runActions ? "" : "not ", readValues ? "" : "not ");
        }
    }

    /** The ids of the agents that are let in. */
    public synchronized Set<String> ids() {
        return Set.copyOf(agents.keySet());
    }

    /** Takes an agent's access back; answers it, or null when there is none of that id. */
    @Nullable
    public synchronized Agent remove(String id) {
        var removed = agents.remove(id);
        if (removed == null) {
            return null;
        }
        lastUsed.remove(id);
        write();
        log.info("Agent '{}' may no longer configure PCPanel", removed.agent().name());
        return removed.agent();
    }

    /** The agent whose request has this {@code Authorization} header; null when it may not use the MCP server. */
    @Nullable
    public Agent authenticate(@Nullable String authorization) {
        if (!StringUtils.startsWithIgnoreCase(authorization, SCHEME)) {
            return null;
        }
        return agentOf(authorization.substring(SCHEME.length()).strip());
    }

    @Nullable
    synchronized Agent agentOf(String token) {
        if (!enabled) {
            return null;
        }
        var given = hash(token).getBytes(StandardCharsets.US_ASCII);
        for (var granted : agents.values()) {
            if (MessageDigest.isEqual(given, granted.tokenHash().getBytes(StandardCharsets.US_ASCII))) {
                lastUsed.put(granted.agent().id(), Instant.now());
                return granted.agent();
            }
        }
        return null;
    }

    static String secret() {
        var bytes = new byte[SECRET_BYTES];
        new SecureRandom().nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    /** A token has 256 random bits, so a plain hash of it cannot be searched. */
    private static String hash(String token) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private void read() {
        if (!Files.isRegularFile(file)) {
            return;
        }
        var stored = new Properties();
        try (var in = Files.newInputStream(file)) {
            stored.load(in);
            enabled = Boolean.parseBoolean(stored.getProperty("enabled"));
            clientSecret = StringUtils.defaultIfBlank(stored.getProperty("clientSecret"), clientSecret);
            for (var i = 0; stored.getProperty(AGENT + i + ".id") != null; i++) {
                var prefix = AGENT + i + ".";
                var agent = new Agent(stored.getProperty(prefix + "id"), stored.getProperty(prefix + "name", ""), Instant.parse(stored.getProperty(prefix + "since", "")),
                        Boolean.parseBoolean(stored.getProperty(prefix + "runActions")),
                        Boolean.parseBoolean(stored.getProperty(prefix + "readValues", "true"))); // one let in before this was asked could read them
                agents.put(agent.id(), new Granted(agent, stored.getProperty(prefix + "client", ""), stored.getProperty(prefix + "token", "")));
            }
        } catch (IOException | RuntimeException e) {
            enabled = false;
            log.warn("Unable to read {}; agents stay switched off", file, e);
        }
    }

    private void write() {
        var stored = new Properties();
        stored.setProperty("enabled", Boolean.toString(enabled));
        stored.setProperty("clientSecret", clientSecret);
        var i = 0;
        for (var granted : agents.values()) {
            var prefix = AGENT + i++ + ".";
            stored.setProperty(prefix + "id", granted.agent().id());
            stored.setProperty(prefix + "name", granted.agent().name());
            stored.setProperty(prefix + "since", granted.agent().since().toString());
            stored.setProperty(prefix + "runActions", Boolean.toString(granted.agent().runActions()));
            stored.setProperty(prefix + "readValues", Boolean.toString(granted.agent().readValues()));
            stored.setProperty(prefix + "client", granted.clientHash());
            stored.setProperty(prefix + "token", granted.tokenHash());
        }
        try {
            var next = file.resolveSibling(FILE + ".tmp");
            try (var out = Files.newOutputStream(next)) {
                stored.store(out, null);
            }
            Files.move(next, file, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            log.error("Unable to write {}; the change lasts until PCPanel restarts", file, e);
        }
    }
}
