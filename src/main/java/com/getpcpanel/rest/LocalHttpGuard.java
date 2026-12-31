package com.getpcpanel.rest;

import java.net.URI;
import java.util.HashSet;
import java.util.Optional;
import java.util.Set;

import org.eclipse.microprofile.config.inject.ConfigProperty;

import io.vertx.core.http.HttpHeaders;
import io.vertx.ext.web.Router;
import io.vertx.ext.web.RoutingContext;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Inject;
import lombok.extern.log4j.Log4j2;

/**
 * Restricts the local HTTP server to the machine it runs on. The server already binds to
 * {@code 127.0.0.1} (so other hosts cannot reach it), but a loopback bind does not stop a website
 * the user visits in a browser from driving the API: WebSockets ignore the same-origin policy
 * (cross-site WebSocket hijacking) and DNS rebinding lets a foreign page reach {@code 127.0.0.1}
 * while keeping its own origin. This guard runs before every REST, static-file and WebSocket-upgrade
 * handler and rejects any request whose {@code Host} header names something other than this machine, or
 * whose {@code Origin} header names something other than this server. The port of an origin counts: a cookie
 * belongs to a host name whatever the port, and {@code SameSite} treats every port of a host as one site, so
 * the browser sends the UI's session cookie along with what a page of any other local web server asks for.
 * On Linux a connection made by a program of another user is refused as well ({@link SameUserConnections}).
 */
@Log4j2
@ApplicationScoped
public class LocalHttpGuard {
    /** Loopback host names accepted in the Host and Origin headers. */
    private static final Set<String> ALLOWED_HOSTS = Set.of("localhost", "127.0.0.1", "::1", "[::1]");

    @ConfigProperty(name = "pcpanel.http.local-only", defaultValue = "true")
    boolean enabled;

    @ConfigProperty(name = "quarkus.http.port", defaultValue = "7654")
    int port;

    /** Ports the UI is served on besides the server's own: the Angular dev server in dev mode. */
    @ConfigProperty(name = "pcpanel.http.allowed-origin-ports")
    Optional<Set<Integer>> extraOriginPorts;

    @Inject SameUserConnections sameUser;

    void register(@Observes Router router) {
        if (!enabled) {
            log.warn("pcpanel.http.local-only is disabled; the loopback Host/Origin guard is OFF");
            return;
        }
        // Lowest order so it runs before the REST/static/WebSocket-upgrade handlers; on success it
        // hands off with next(), otherwise it ends the request with 403.
        router.route().order(Integer.MIN_VALUE).handler(this::guard);
        log.info("Restricting HTTP access to loopback connections only (Host/Origin guard active)");
    }

    private void guard(RoutingContext ctx) {
        var host = ctx.request().getHeader(HttpHeaders.HOST);
        var origin = ctx.request().getHeader(HttpHeaders.ORIGIN);
        if (allowed(host, origin) && sameUser.allowed(ctx.request())) {
            ctx.next();
            return;
        }
        log.debug("Rejected non-local request {} {} (Host={}, Origin={})", ctx.request().method(), ctx.request().path(), host, origin);
        ctx.response().setStatusCode(403).end("Forbidden: this server only accepts local connections");
    }

    /** Whether a request with these {@code Host} and {@code Origin} headers comes from this machine and, in a browser, from our own UI. */
    boolean allowed(String hostHeader, String originHeader) {
        var ports = new HashSet<>(extraOriginPorts.orElse(Set.of()));
        ports.add(port);
        return hostAllowed(hostHeader) && originAllowed(originHeader, ports);
    }

    /** A request's Host must name a loopback host — defeats DNS rebinding (attacker Host is their domain). */
    static boolean hostAllowed(String hostHeader) {
        return hostHeader != null && !hostHeader.isBlank() && ALLOWED_HOSTS.contains(stripPort(hostHeader.trim()));
    }

    /**
     * The browser sets Origin on cross-site requests and on WebSocket handshakes, and a page cannot
     * forge it; rejecting every Origin but the UI's own (http, a loopback host, one of {@code ports})
     * defeats CSRF and cross-site WebSocket hijacking. An
     * absent Origin is allowed (non-browser clients omit it and the Host check is the backstop); a
     * literal {@code null} Origin (opaque: sandboxed iframe, {@code file://}, {@code data:}) is not
     * our own UI and is rejected.
     */
    static boolean originAllowed(String originHeader, Set<Integer> ports) {
        if (originHeader == null || originHeader.isBlank()) {
            return true;
        }
        if ("null".equalsIgnoreCase(originHeader.trim())) {
            return false;
        }
        try {
            var origin = URI.create(originHeader.trim());
            // A browser leaves out the scheme's default port.
            var originPort = origin.getPort() == -1 ? 80 : origin.getPort();
            return "http".equalsIgnoreCase(origin.getScheme()) && origin.getHost() != null
                    && ALLOWED_HOSTS.contains(origin.getHost()) && ports.contains(originPort);
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private static String stripPort(String authority) {
        if (authority.startsWith("[")) { // IPv6 literal, e.g. [::1]:7654
            var end = authority.indexOf(']');
            return end >= 0 ? authority.substring(0, end + 1) : authority;
        }
        var colon = authority.indexOf(':');
        return colon >= 0 ? authority.substring(0, colon) : authority;
    }
}
