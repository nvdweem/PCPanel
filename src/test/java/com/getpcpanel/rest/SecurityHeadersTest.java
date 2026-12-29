package com.getpcpanel.rest;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import io.vertx.core.Vertx;
import io.vertx.ext.web.Router;

class SecurityHeadersTest {
    private static Vertx vertx;
    private static int port;

    @BeforeAll
    static void start() {
        vertx = Vertx.vertx();
        var router = Router.router(vertx);
        new SecurityHeaders().register(router);
        router.route().order(Integer.MIN_VALUE).handler(ctx -> {
            if (ctx.normalizedPath().equals("/refused")) {
                ctx.response().setStatusCode(403).end();
            } else {
                ctx.next();
            }
        });
        router.route("/page").handler(ctx -> ctx.response().end("page"));
        router.route("/deep").handler(ctx -> ctx.reroute("/page"));
        router.route("/own").handler(ctx -> ctx.response().putHeader("Content-Security-Policy", "default-src 'none'").end());
        port = vertx.createHttpServer().requestHandler(router).listen(0, "127.0.0.1").toCompletionStage().toCompletableFuture().join().actualPort();
    }

    @AfterAll
    static void stop() {
        vertx.close().toCompletionStage().toCompletableFuture().join();
    }

    private static HttpResponse<Void> get(String path) throws IOException, InterruptedException {
        try (var client = HttpClient.newHttpClient()) {
            return client.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path)).build(), HttpResponse.BodyHandlers.discarding());
        }
    }

    @Test
    void everyResponseCarriesThem() throws Exception {
        for (var path : List.of("/page", "/deep", "/refused", "/missing")) {
            var headers = get(path).headers();

            assertEquals(List.of("DENY"), headers.allValues("X-Frame-Options"), path);
            assertEquals(List.of("frame-ancestors 'none'"), headers.allValues("Content-Security-Policy"), path);
            assertEquals(List.of("nosniff"), headers.allValues("X-Content-Type-Options"), path);
            assertEquals(List.of("no-referrer"), headers.allValues("Referrer-Policy"), path);
        }
    }

    @Test
    void aResponseKeepsItsOwnPolicy() throws Exception {
        assertEquals(List.of("default-src 'none'"), get("/own").headers().allValues("Content-Security-Policy"));
    }
}
