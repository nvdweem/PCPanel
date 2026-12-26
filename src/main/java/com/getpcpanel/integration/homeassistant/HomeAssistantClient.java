package com.getpcpanel.integration.homeassistant;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.getpcpanel.integration.homeassistant.dto.HomeAssistantServer;
import com.getpcpanel.util.SharedHttpClient;

import lombok.Getter;
import lombok.extern.log4j.Log4j2;

/**
 * Minimal Home Assistant REST client for one configured server. The Home Assistant API is plain
 * authenticated HTTP+JSON, so this is built on the JDK's {@link HttpClient} rather than pulling in
 * a dependency — only the few calls the integration actually needs are implemented (ping and
 * call a service; {@link HomeAssistantSocket} gives the states).
 *
 * @see <a href="https://developers.home-assistant.io/docs/api/rest/">Home Assistant REST API</a>
 */
@Log4j2
class HomeAssistantClient {
    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(10);
    private static final int MAX_CHANGED = 5;

    @Getter private final HomeAssistantServer server;
    private final String baseUrl;
    private final ObjectMapper mapper;

    public HomeAssistantClient(HomeAssistantServer server, ObjectMapper mapper) {
        this.server = server;
        this.mapper = mapper;
        var u = server.url() == null ? "" : server.url().trim();
        while (u.endsWith("/")) {
            u = u.substring(0, u.length() - 1);
        }
        baseUrl = u;
    }

    private HttpRequest.Builder request(String path) {
        return HttpRequest.newBuilder(URI.create(baseUrl + path))
                .timeout(REQUEST_TIMEOUT)
                .header("Authorization", "Bearer " + (server.token() == null ? "" : server.token().trim()))
                .header("Content-Type", "application/json");
    }

    /** {@code GET /api/} — succeeds only with a reachable server and a valid token. */
    public boolean ping() {
        return ping(REQUEST_TIMEOUT);
    }

    /**
     * {@code GET /api/} with an explicit timeout. The UI status poll uses a short one so a dead server
     * can't pin a REST worker thread for the full 10s service-call timeout.
     */
    public boolean ping(Duration timeout) {
        if (baseUrl.isEmpty()) {
            return false;
        }
        try {
            var resp = SharedHttpClient.get().send(request("/api/").timeout(timeout).GET().build(), HttpResponse.BodyHandlers.ofString());
            return isSuccess(resp.statusCode());
        } catch (Exception e) {
            log.debug("Home Assistant ping failed for {}: {}", baseUrl, e.getMessage());
            return false;
        }
    }

    /**
     * {@code POST /api/services/{domain}/{service}} with {@code data} as the JSON body. Sent asynchronously so it never
     * blocks the single command-handler thread — a slow or unreachable HA server must not stall volume knobs,
     * keystrokes, etc. for every device. The result says in words how it went and never fails; a failure is logged too.
     */
    public CompletableFuture<String> callService(String domain, String service, Map<String, Object> data) {
        var name = domain + "." + service;
        try {
            var body = mapper.writeValueAsString(data == null ? Map.of() : data);
            return SharedHttpClient.get().sendAsync(request("/api/services/" + domain + "/" + service)
                                    .POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString())
                            .handle((resp, ex) -> {
                                if (ex != null) {
                                    var cause = ex instanceof CompletionException && ex.getCause() != null ? ex.getCause() : ex;
                                    log.warn("Home Assistant service call {} failed: {}", name, cause.toString());
                                    return "Home Assistant could not be reached for " + name + " (" + cause.getClass().getSimpleName() + ")";
                                }
                                if (!isSuccess(resp.statusCode())) {
                                    log.warn("Home Assistant service {} returned HTTP {}: {}", name, resp.statusCode(), resp.body());
                                    return "Home Assistant refused " + name + ": " + reason(resp);
                                }
                                return "Home Assistant did " + name + changed(resp.body());
                            });
        } catch (Exception e) {
            log.warn("Home Assistant service call {} failed: {}", name, e.getMessage());
            return CompletableFuture.completedFuture("Home Assistant was not asked for " + name + ": " + e.getMessage());
        }
    }

    private String reason(HttpResponse<String> resp) {
        try {
            var message = mapper.readTree(resp.body()).path("message").asText();
            return "HTTP " + resp.statusCode() + (message.isBlank() ? "" : ", " + message);
        } catch (JsonProcessingException e) {
            return "HTTP " + resp.statusCode();
        }
    }

    /** What changed while the action ran, which is what Home Assistant answers. */
    private String changed(String body) {
        try {
            var states = new ArrayList<String>();
            for (var state : mapper.readTree(body)) {
                states.add(state.path("entity_id").asText() + " is now " + state.path("state").asText());
            }
            if (states.isEmpty()) {
                return ", and gave no changed state: it was so already, takes longer to change, or there is no such entity";
            }
            var more = states.size() - MAX_CHANGED;
            return "; " + String.join(", ", states.subList(0, Math.min(MAX_CHANGED, states.size()))) + (more > 0 ? " and " + more + " more" : "");
        } catch (JsonProcessingException e) {
            return "";
        }
    }

    private static boolean isSuccess(int statusCode) {
        return statusCode >= 200 && statusCode < 300;
    }
}
