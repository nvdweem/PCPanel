package com.getpcpanel.rest;

import java.util.Map;

import io.quarkus.runtime.LaunchMode;
import io.vertx.ext.web.Router;
import io.vertx.ext.web.RoutingContext;
import jakarta.annotation.Priority;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;

/**
 * Tells the browser that no page may show PCPanel's in a frame (a click on a framed page can be steered), to take each
 * response for the type it says it is, and to name no page of PCPanel to other sites. The content security policy also
 * keeps the UI to what PCPanel serves itself: scripts only from its own files (none written in a page, so text that ends up
 * in one can't run), pictures from itself or held in the page, and connections only to itself. So a value from outside
 * (a setup's color, a name) can make the page neither run nor fetch anything. Styles in the page are Angular's own.
 * A response that sets one of these headers itself keeps its own, as the agents' login page does with its stricter policy.
 */
@ApplicationScoped
public class SecurityHeaders {
    /** Dev mode serves the UI from Angular's dev server, whose live reload writes scripts into the page. */
    static final String FRAMES_ONLY = "frame-ancestors 'none'";
    static final String POLICY = "default-src 'self'; script-src 'self'; style-src 'self' 'unsafe-inline'; img-src 'self' data: blob:; font-src 'self'; "
                                 + "connect-src 'self' ws://127.0.0.1:* ws://localhost:*; object-src 'none'; base-uri 'self'; form-action 'self'; " + FRAMES_ONLY;
    private static final Map<String, String> HEADERS = Map.of(
            "X-Frame-Options", "DENY",
            "Content-Security-Policy", LaunchMode.current() == LaunchMode.DEVELOPMENT ? FRAMES_ONLY : POLICY,
            "X-Content-Type-Options", "nosniff",
            "Referrer-Policy", "no-referrer");

    void register(@Observes @Priority(1) Router router) {
        // Registered ahead of the guards, which share the first order, so their refusals carry the headers too.
        router.route().order(Integer.MIN_VALUE).handler(SecurityHeaders::stamp);
    }

    private static void stamp(RoutingContext ctx) {
        ctx.addHeadersEndHandler(v -> {
            var headers = ctx.response().headers();
            HEADERS.forEach((name, value) -> {
                if (!headers.contains(name)) {
                    headers.set(name, value);
                }
            });
        });
        ctx.next();
    }
}
