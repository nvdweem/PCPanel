package com.getpcpanel.integration.homeassistant;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.Map;

import javax.annotation.Nullable;

import org.apache.commons.lang3.StringUtils;

import com.getpcpanel.commands.ActionReports;
import com.getpcpanel.integration.homeassistant.dto.HomeAssistantServer;
import com.getpcpanel.integration.homeassistant.dto.HomeAssistantServerStatus;
import com.getpcpanel.profile.SaveService;
import com.getpcpanel.profile.SaveService.SaveEvent;
import com.getpcpanel.util.concurrent.Debouncer;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Inject;
import lombok.extern.log4j.Log4j2;
import tools.jackson.databind.ObjectMapper;

/**
 * Owns the configured Home Assistant connections and is the single entry point the Home Assistant
 * commands use to talk to a server. Clients are rebuilt whenever the save file changes. A request
 * with no explicit server id resolves to the first server that is on,
 * which is what lets single-server setups skip server selection entirely.
 */
@Log4j2
@ApplicationScoped
public class HomeAssistantService {
    /** How long a ping result is reused before the server is probed again. */
    private static final long STATUS_TTL_MS = 5_000L;
    /** Short timeout for the UI status probe so an unreachable server can't pin a REST worker thread for
     *  the full 10s service-call timeout (and N dead servers don't add up to N*10s). */
    private static final java.time.Duration STATUS_PING_TIMEOUT = java.time.Duration.ofSeconds(2);
    /** How long a value sent wins over the one read back, which lags while the device changes. */
    private static final long SENT_WINS_MS = 2_000L;
    /** Shown for plain-http servers on non-local hosts; local http installs are the norm and must not warn. */
    private static final String PLAIN_HTTP_WARNING = "Plain HTTP to a non-local host: the access token is sent unencrypted. Use https.";

    @Inject SaveService saveService;
    @Inject ObjectMapper objectMapper;
    @Inject Debouncer debouncer;

    // serverId -> client, rebuilt on every save so url/token edits take effect immediately.
    private final Map<String, HomeAssistantClient> clients = new ConcurrentHashMap<>();
    private final Map<String, Sent> sent = new ConcurrentHashMap<>();
    private final Map<String, CachedStatus> statusCache = new ConcurrentHashMap<>();
    // Server ids already warned about plain http over a non-local network, so the warning logs once per run.
    private final Set<String> plainHttpWarned = ConcurrentHashMap.newKeySet();

    void onSave(@Observes SaveEvent event) {
        rebuild();
    }

    private synchronized void rebuild() {
        clients.clear();
        statusCache.clear();
        for (var server : servers()) {
            if (server.enabled() && StringUtils.isNotBlank(server.id())) {
                clients.put(server.id(), new HomeAssistantClient(server, objectMapper));
            }
        }
    }

    public List<HomeAssistantServer> servers() {
        return saveService.get().getHomeAssistantServers();
    }

    /**
     * Resolves the client to use for a command. A blank/{@code null} id takes the first server that is
     * on: new servers go to the end of the list, so adding one leaves those commands where they were.
     * A server that is off resolves to nothing.
     */
    @Nullable
    public HomeAssistantClient resolve(@Nullable String serverId) {
        if (clients.isEmpty()) {
            rebuild();
        }
        if (StringUtils.isBlank(serverId)) {
            return servers().stream().filter(s -> StringUtils.isNotBlank(s.id())).map(s -> clients.get(s.id())).filter(Objects::nonNull).findFirst().orElse(null);
        }
        return clients.get(serverId);
    }

    /** Parse a pasted Home Assistant action YAML and perform it on the resolved server; how it went goes to {@link ActionReports}. */
    public void callAction(@Nullable String serverId, String actionYaml) {
        ActionReports.report(call(serverId, actionYaml));
    }

    /** An action is not sent: a value its template filled in would have made it another action ({@link HaActionYaml#filledIn}). */
    public void refused() {
        log.warn("Home Assistant action not sent: a value filled in by its template would have changed what it does");
        ActionReports.report(CompletableFuture.completedFuture("Home Assistant was not asked: a value the action filled in would have changed what it does"));
    }

    private CompletableFuture<String> call(@Nullable String serverId, String actionYaml) {
        var client = resolve(serverId);
        if (client == null) {
            log.warn("Home Assistant: no server resolved for id '{}' (configured: {})", serverId, clients.size());
            return CompletableFuture.completedFuture("Home Assistant was not asked: this server isn't set up, or is off");
        }
        var server = client.getServer();
        if (HaUrls.isNonLocalPlainHttp(server.url()) && plainHttpWarned.add(server.id())) {
            log.warn("Home Assistant server '{}' ({}) uses plain HTTP to a non-local host; the access token is sent unencrypted", server.name(), server.url());
        }
        var parsed = HaActionYaml.parse(actionYaml);
        if (parsed == null) {
            return CompletableFuture.completedFuture("Home Assistant was not asked: the action isn't YAML with 'action: domain.name'");
        }
        return client.callService(parsed.domain(), parsed.service(), parsed.data());
    }

    /**
     * High-frequency variant for analog sends: when the configured debounce window is &gt; 0, the call
     * is leading+trailing throttled per {@code key} (first move sent instantly, then at most one per
     * window, final value never dropped). With no window configured it sends immediately.
     */
    public void callActionThrottled(Object key, @Nullable String serverId, String actionYaml) {
        var window = debounceMs();
        if (window <= 0) {
            callAction(serverId, actionYaml);
            return;
        }
        debouncer.throttleLeading(key, () -> callAction(serverId, actionYaml), window, TimeUnit.MILLISECONDS);
    }

    /** Notes the value an action that also reads it was sent with. */
    public void sent(String key, double value) {
        var now = System.currentTimeMillis();
        sent.values().removeIf(s -> now - s.at() > SENT_WINS_MS);
        sent.put(key, new Sent(value, now));
    }

    /** The value sent for {@code key} a moment ago, or null: until the light has changed, its state is still the one from before. */
    @Nullable
    public Double justSent(String key) {
        var last = sent.get(key);
        return last == null || System.currentTimeMillis() - last.at() > SENT_WINS_MS ? null : Double.valueOf(last.value());
    }

    private int debounceMs() {
        var ms = saveService.get().getHomeAssistantDebounceMs();
        return ms == null ? 0 : ms;
    }

    /** Per-server connection state for the UI, ping results cached briefly to stay cheap to poll. */
    public List<HomeAssistantServerStatus> serverStatuses() {
        var out = new ArrayList<HomeAssistantServerStatus>();
        for (var server : servers()) {
            out.add(new HomeAssistantServerStatus(server.id(), server.name(), server.url(), server.enabled(), isConnected(server.id()), warningFor(server.url())));
        }
        return out;
    }

    @Nullable
    private static String warningFor(@Nullable String url) {
        return HaUrls.isNonLocalPlainHttp(url) ? PLAIN_HTTP_WARNING : null;
    }

    /** True when any configured server is currently reachable. Drives the settings status dot. */
    public boolean isAnyConnected() {
        return servers().stream().anyMatch(s -> isConnected(s.id()));
    }

    public boolean isConnected(@Nullable String serverId) {
        var client = resolve(serverId);
        if (client == null) {
            return false;
        }
        var id = client.getServer().id();
        var cached = statusCache.get(id);
        var now = System.currentTimeMillis();
        if (cached != null && cached.expiry() > now) {
            return cached.connected();
        }
        var connected = client.ping(STATUS_PING_TIMEOUT);
        statusCache.put(id, new CachedStatus(connected, now + STATUS_TTL_MS));
        return connected;
    }

    private record Sent(double value, long at) {
    }

    private record CachedStatus(boolean connected, long expiry) {
    }
}
