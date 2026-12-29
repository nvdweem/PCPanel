package com.getpcpanel.rest;

import java.util.Map;

import io.vertx.ext.web.Router;
import io.vertx.ext.web.RoutingContext;
import jakarta.annotation.Priority;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;

/**
 * Tells the browser that no page may show PCPanel's in a frame (a click on a framed page can be steered), to take each
 * response for the type it says it is, and to name no page of PCPanel to other sites. A response that sets one of these
 * headers itself keeps its own, as the agents' login page does with its stricter policy.
 */
@ApplicationScoped
public class SecurityHeaders {
    private static final Map<String, String> HEADERS = Map.of(
            "X-Frame-Options", "DENY",
            "Content-Security-Policy", "frame-ancestors 'none'",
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
