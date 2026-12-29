package com.getpcpanel.agent.rest;

import java.util.Locale;
import java.util.regex.Pattern;

import javax.annotation.Nullable;

import org.eclipse.microprofile.config.inject.ConfigProperty;

import jakarta.enterprise.context.ApplicationScoped;

/**
 * Where agents find PCPanel: by {@code 127.0.0.1}, the address the server listens on, as {@code localhost} can also mean
 * {@code ::1}, where another program could listen. An agent whose configuration says {@code localhost} works as well: it
 * expects the login to name the address it was given, so it is told its own name for this computer.
 */
@ApplicationScoped
public class AgentAddress {
    static final String HOST = "127.0.0.1";
    private static final Pattern OTHER_NAME = Pattern.compile("(localhost|\\[::1])(:\\d+)?", Pattern.CASE_INSENSITIVE);

    @ConfigProperty(name = "quarkus.http.port", defaultValue = "7654") int port;

    public String base() {
        return "http://" + HOST + ":" + port;
    }

    /** {@link #base()} by the name in a request's {@code Host} header; another host than this computer isn't repeated. */
    public String base(@Nullable String hostHeader) {
        var name = hostHeader == null ? null : OTHER_NAME.matcher(hostHeader.trim());
        return name != null && name.matches() ? "http://" + name.group(1).toLowerCase(Locale.ROOT) + ":" + port : base();
    }

    public String mcp() {
        return base() + "/mcp";
    }

    /** Whether a request came by another name of this computer than {@link #HOST}, which the UI's session belongs to. */
    static boolean isOtherName(@Nullable String hostHeader) {
        return hostHeader != null && OTHER_NAME.matcher(hostHeader.trim()).matches();
    }

    /** Whether two addresses are the same one, whichever name of this computer they use. */
    public static boolean same(@Nullable String a, @Nullable String b) {
        return a != null && b != null && byNumber(a).equals(byNumber(b));
    }

    private static String byNumber(String address) {
        return address.replaceFirst("^(?i)http://(localhost|\\[::1])(?=[:/]|$)", "http://" + HOST);
    }
}
