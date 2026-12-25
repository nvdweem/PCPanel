package com.getpcpanel.agent;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Properties;
import java.util.Set;

import javax.annotation.Nullable;

import org.apache.commons.lang3.StringUtils;

import com.getpcpanel.util.io.FileUtil;

import jakarta.annotation.PostConstruct;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import lombok.extern.log4j.Log4j2;

/**
 * Whether agents may configure the app through its MCP server, and the key they need for it. Kept in a file of its own
 * rather than in the save, because undo and restoring a backup replace the whole save, which would bring back a key that
 * was revoked.
 *
 * <p>The key alone lets nobody in: the first time an agent connects, the user has to agree to it in the app
 * ({@link AgentRequests}). Agents are told apart by the name they give themselves, which the key's holder could make up,
 * so this decision belongs to the key: a new key starts without agents. Only a hash of the key is stored; the key itself is shown once, when it is made.
 */
@Log4j2
@ApplicationScoped
public class AgentAccess {
    static final String FILE = "agent-access.properties";
    static final String KEY_PREFIX = "pcpanel_";
    private static final String AGENT = "agent.";
    private static final String SCHEME = "Bearer ";
    private static final int KEY_BYTES = 32;

    @Inject FileUtil fileUtil;

    private Path file;
    private boolean enabled;
    @Nullable private String keyHash;
    /** The agents the user let in with this key, by the name they give themselves. */
    private final Set<String> agents = new LinkedHashSet<>();
    @Nullable private volatile Instant lastUsed;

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

    public synchronized boolean hasKey() {
        return keyHash != null;
    }

    /** When an agent last used its key since the app started; null when none did. */
    @Nullable
    public Instant lastUsed() {
        return lastUsed;
    }

    public synchronized void setEnabled(boolean enabled) {
        this.enabled = enabled;
        write();
        log.info("Agents may {} configure PCPanel", enabled ? "now" : "no longer");
    }

    /** Makes a new key, replacing the one there was, and answers it. */
    public synchronized String newKey() {
        var bytes = new byte[KEY_BYTES];
        new SecureRandom().nextBytes(bytes);
        var key = KEY_PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        keyHash = hash(key);
        agents.clear();
        lastUsed = null;
        write();
        log.info("Made a new key for agents");
        return key;
    }

    public synchronized void revokeKey() {
        keyHash = null;
        agents.clear();
        lastUsed = null;
        write();
        log.info("Revoked the agents' key");
    }

    /** The agents that were let in. */
    public synchronized List<String> agents() {
        return List.copyOf(agents);
    }

    /** Whether agent {@code name} was let in, and agents are still switched on. */
    public synchronized boolean isLetIn(String name) {
        return enabled && keyHash != null && agents.contains(name);
    }

    public synchronized void letIn(String name) {
        if (keyHash != null && agents.add(name)) {
            write();
            log.info("Agent '{}' may configure PCPanel", name);
        }
    }

    public synchronized void remove(String name) {
        if (agents.remove(name)) {
            write();
            log.info("Agent '{}' may no longer configure PCPanel", name);
        }
    }

    /** Whether a request with this {@code Authorization} header may use the MCP server. */
    public synchronized boolean allows(@Nullable String authorization) {
        if (!enabled || keyHash == null || !StringUtils.startsWithIgnoreCase(authorization, SCHEME)) {
            return false;
        }
        var given = hash(authorization.substring(SCHEME.length()).strip());
        if (!MessageDigest.isEqual(given.getBytes(StandardCharsets.US_ASCII), keyHash.getBytes(StandardCharsets.US_ASCII))) {
            return false;
        }
        lastUsed = Instant.now();
        return true;
    }

    /** The key has 256 random bits, so a plain hash of it cannot be searched. */
    private static String hash(String key) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(key.getBytes(StandardCharsets.UTF_8)));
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
            keyHash = StringUtils.trimToNull(stored.getProperty("keyHash"));
            for (var i = 0; keyHash != null && stored.getProperty(AGENT + i) != null; i++) {
                agents.add(stored.getProperty(AGENT + i));
            }
        } catch (IOException | IllegalArgumentException e) {
            log.warn("Unable to read {}; agents stay switched off", file, e);
        }
    }

    private void write() {
        var stored = new Properties();
        stored.setProperty("enabled", Boolean.toString(enabled));
        if (keyHash != null) {
            stored.setProperty("keyHash", keyHash);
        }
        var i = 0;
        for (var agent : agents) {
            stored.setProperty(AGENT + i++, agent);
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
