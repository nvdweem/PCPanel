package com.getpcpanel.agent.rest;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Objects;

import javax.annotation.Nullable;

import org.apache.commons.lang3.StringUtils;
import org.eclipse.microprofile.config.inject.ConfigProperty;

import com.getpcpanel.agent.AgentAccess;
import com.getpcpanel.agent.AgentOAuth;
import com.getpcpanel.agent.AgentOAuth.OAuthException;
import com.getpcpanel.rest.auth.SessionAuthFilter;
import com.getpcpanel.rest.auth.SessionTokenService;
import com.getpcpanel.util.app.ShowMainEvent;

import io.vertx.core.http.HttpServerRequest;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Event;
import jakarta.inject.Inject;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.CookieParam;
import jakarta.ws.rs.FormParam;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.HeaderParam;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * The addresses of the login agents go through ({@link AgentOAuth}). None needs the UI's session, since an agent and the
 * browser it opens have none. So the login page can't allow anything by itself: its buttons use the UI's API, which takes
 * the session, and in a browser without one the user answers in PCPanel, which the page brings up.
 *
 * <p>An agent refuses a login that names another address than it was given, so the descriptions repeat the name for this
 * computer the request came by ({@link AgentAddress}). The login page itself is always shown on the UI's own, whose
 * session it takes.
 */
@Path("/")
@ApplicationScoped
@Produces(MediaType.APPLICATION_JSON)
public class AgentOAuthResource {
    private static final int MAX_BODY = 20_000;

    @Inject AgentOAuth oauth;
    @Inject AgentAccess access;
    @Inject AgentAddress address;
    @Inject SessionTokenService sessions;
    @Inject ObjectMapper mapper;
    @Inject Event<ShowMainEvent> showMain;
    @ConfigProperty(name = "pcpanel.http.require-session", defaultValue = "true") boolean requireSession;

    /** Where the MCP server's login is (RFC 9728), at the address with and without the server's own path. */
    @GET
    @Path("/.well-known/oauth-protected-resource{path:(/mcp)?}")
    public Response resource(@HeaderParam("Host") String host) {
        var base = address.base(host);
        var node = mapper.createObjectNode().put("resource", base + "/mcp").put("resource_name", "PCPanel");
        node.putArray("authorization_servers").add(base);
        node.putArray("bearer_methods_supported").add("header");
        return json(200, node);
    }

    /** How to log in (RFC 8414). */
    @GET
    @Path("/.well-known/oauth-authorization-server{path:(/mcp)?}")
    public Response server(@HeaderParam("Host") String host) {
        var base = address.base(host);
        var node = mapper.createObjectNode().put("issuer", base)
                         .put("authorization_endpoint", base + "/oauth/authorize")
                         .put("token_endpoint", base + "/oauth/token")
                         .put("registration_endpoint", base + "/oauth/register")
                         .put("revocation_endpoint", base + "/oauth/revoke");
        node.putArray("response_types_supported").add("code");
        node.putArray("grant_types_supported").add("authorization_code");
        node.putArray("code_challenge_methods_supported").add("S256");
        node.putArray("token_endpoint_auth_methods_supported").add("none");
        node.putArray("revocation_endpoint_auth_methods_supported").add("none");
        return json(200, node);
    }

    /** An agent registers itself (RFC 7591). */
    @POST
    @Path("/oauth/register")
    @Consumes(MediaType.APPLICATION_JSON)
    public Response register(String body) {
        return answer(() -> {
            JsonNode given;
            try {
                given = StringUtils.length(body) > MAX_BODY ? null : mapper.readTree(StringUtils.defaultString(body));
            } catch (JacksonException e) {
                given = null;
            }
            if (given == null || !given.isObject()) {
                return error("invalid_client_metadata", "Send the registration as JSON");
            }
            var redirects = given.path("redirect_uris").valueStream().map(n -> n.asString("")).toList();
            var name = given.path("client_name").asString(null);
            var node = mapper.createObjectNode().put("client_id", oauth.register(name, redirects));
            if (name != null) {
                node.put("client_name", name);
            }
            redirects.forEach(node.putArray("redirect_uris")::add);
            node.putArray("grant_types").add("authorization_code");
            node.putArray("response_types").add("code");
            node.put("token_endpoint_auth_method", "none");
            return json(201, node);
        });
    }

    /** The page an agent opens in the browser for the user to let it in. */
    @GET
    @Path("/oauth/authorize")
    @Produces(MediaType.TEXT_HTML)
    public Response authorize(@QueryParam("client_id") String clientId, @QueryParam("redirect_uri") String redirect,
            @QueryParam("response_type") String responseType, @QueryParam("code_challenge") String challenge,
            @QueryParam("code_challenge_method") String method, @QueryParam("state") String state, @QueryParam("resource") String resource,
            @CookieParam(SessionAuthFilter.COOKIE_NAME) String session, @HeaderParam("Host") String host, @Context HttpServerRequest request) {
        if (AgentAddress.isOtherName(host)) {
            return Response.status(Response.Status.SEE_OTHER).header("Location", address.base() + "/oauth/authorize?" + StringUtils.defaultString(request.query()))
                           .header("Cache-Control", "no-store").header("Referrer-Policy", "no-referrer").build();
        }
        try {
            if (!isOurs(resource)) {
                throw new OAuthException("invalid_target", "The agent wants to log in to something other than PCPanel.");
            }
            var login = oauth.begin(clientId, redirect, responseType, challenge, method, state);
            var canAnswer = !requireSession || sessions.isValidSession(session);
            if (!canAnswer && oauth.showOnce(login)) {
                showMain.fire(new ShowMainEvent());
            }
            return page(200, canAnswer ? "ask" : "elsewhere", login.name(), "", login.id(), login.request());
        } catch (OAuthException e) {
            return page(400, "failed", "", e.getMessage(), "", "");
        }
    }

    /** How the login of a page stands, and where the browser goes from there. */
    @GET
    @Path("/oauth/login/{id}")
    public Response login(@PathParam("id") String id) {
        var state = oauth.state(id);
        var node = mapper.createObjectNode().put("state", state == null ? "over" : state.name());
        var destination = oauth.destination(id);
        if (destination != null) {
            node.put("destination", destination);
        }
        return json(200, node);
    }

    @POST
    @Path("/oauth/token")
    @Consumes(MediaType.APPLICATION_FORM_URLENCODED)
    public Response token(@FormParam("grant_type") String grant, @FormParam("client_id") String clientId, @FormParam("code") String code,
            @FormParam("redirect_uri") String redirect, @FormParam("code_verifier") String verifier, @FormParam("resource") String resource) {
        return answer(() -> {
            if (!"authorization_code".equals(grant)) {
                return error("unsupported_grant_type", "Only authorization_code");
            }
            if (!isOurs(resource)) {
                return error("invalid_target", "This is not PCPanel's address");
            }
            return json(200, mapper.createObjectNode().put("access_token", oauth.redeem(clientId, code, redirect, verifier)).put("token_type", "Bearer"));
        });
    }

    /** An agent that logs out gives its access back (RFC 7009). */
    @POST
    @Path("/oauth/revoke")
    @Consumes(MediaType.APPLICATION_FORM_URLENCODED)
    public Response revoke(@FormParam("token") String token) {
        oauth.revoke(token);
        return json(200, mapper.createObjectNode());
    }

    /** Whether {@code resource} (RFC 8707) is this server; older agents leave it out. */
    private boolean isOurs(@Nullable String resource) {
        if (StringUtils.isBlank(resource)) {
            return true;
        }
        var given = StringUtils.removeEnd(resource, "/");
        return AgentAddress.same(given, address.mcp()) || AgentAddress.same(given, address.base());
    }

    private interface Work {
        Response run();
    }

    private Response answer(Work work) {
        try {
            return work.run();
        } catch (OAuthException e) {
            return error(e.error(), e.getMessage());
        }
    }

    private Response error(String code, String message) {
        return json(400, mapper.createObjectNode().put("error", code).put("error_description", message));
    }

    private static Response json(int status, ObjectNode body) {
        return Response.status(status).type(MediaType.APPLICATION_JSON).entity(body).header("Cache-Control", "no-store").build();
    }

    private static Response page(int status, String view, String name, String message, String login, String request) {
        var html = Page.HTML;
        for (var value : Map.of("VIEW", view, "NAME", name, "MESSAGE", message, "LOGIN", login, "REQUEST", request).entrySet()) {
            html = html.replace("%" + value.getKey() + "%", escape(value.getValue()));
        }
        // No other page may show this one in a frame to trick the user into the buttons.
        return Response.status(status).type("text/html;charset=UTF-8").entity(html).header("Cache-Control", "no-store")
                       .header("Referrer-Policy", "no-referrer")
                       .header("X-Frame-Options", "DENY")
                       .header("Content-Security-Policy", "default-src 'none'; style-src 'unsafe-inline'; script-src 'self'; connect-src 'self'; frame-ancestors 'none'; base-uri 'none'; form-action 'none'")
                       .build();
    }

    /** {@code text} as it stands in the page, also inside an attribute; a % can't start another of the page's values. */
    static String escape(String text) {
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&#39;").replace("%", "&#37;");
    }

    @GET
    @Path("/oauth/authorize.js")
    @Produces("text/javascript")
    public Response script() {
        return Response.ok(Page.SCRIPT).header("Cache-Control", "no-cache").build();
    }

    private static final class Page {
        static final String HTML = read("authorize.html");
        static final String SCRIPT = read("authorize.js");

        private static String read(String name) {
            try (var in = Objects.requireNonNull(AgentOAuthResource.class.getResourceAsStream("/agent/" + name), name)) {
                return new String(in.readAllBytes(), StandardCharsets.UTF_8);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
    }
}
