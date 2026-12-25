package com.getpcpanel.agent;

import java.time.Duration;

import org.apache.commons.lang3.StringUtils;

import io.quarkiverse.mcp.server.InitialCheck;
import io.quarkiverse.mcp.server.InitialRequest;
import io.quarkiverse.mcp.server.McpConnection;
import io.quarkus.vertx.http.runtime.CurrentVertxRequest;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

/**
 * Lets an agent connect only once the user agreed to it in the app. A new agent's connection waits a little for the answer,
 * so it goes through when the user is there; otherwise it is told to try again.
 */
@ApplicationScoped
public class AgentDoor implements InitialCheck {
    /** Under the 30 seconds clients commonly wait for a server to start. */
    static final Duration WAIT = Duration.ofSeconds(20);
    private static final int MAX_NAME = 60;

    @Inject AgentAccess access;
    @Inject AgentRequests requests;
    @Inject CurrentVertxRequest current;

    @Override
    public Uni<CheckResult> perform(InitialRequest request) {
        if (isDevServer()) {
            return CheckResult.success();
        }
        var name = name(request);
        if (access.isLetIn(name)) {
            return CheckResult.success();
        }
        return Uni.createFrom().completionStage(() -> requests.letIn(name))
                  .ifNoItem().after(WAIT).recoverWithItem(false)
                  .map(ok -> ok ? CheckResult.SUCCESS
                          : new CheckResult(true, "The user has to let you in first: ask them to open PCPanel and allow '" + name + "', then connect again"));
    }

    /** Every MCP server asks this check; the dev one ({@code /mcp-dev}) has the UI's session instead. */
    private boolean isDevServer() {
        var context = current.getCurrent();
        return context != null && ("/mcp-dev".equals(context.normalizedPath()) || context.normalizedPath().startsWith("/mcp-dev/"));
    }

    /** The name of the agent behind {@code connection}, which must still be let in: the user may have removed it meanwhile. */
    public String agent(McpConnection connection) {
        var name = name(connection.initialRequest());
        if (!access.isLetIn(name)) {
            throw new AgentException("The user no longer lets you configure PCPanel");
        }
        return name;
    }

    static String name(InitialRequest request) {
        var given = request.implementation() == null ? null : request.implementation().name();
        var tidy = StringUtils.defaultString(given).replaceAll("[^\\p{L}\\p{N}\\p{P} ]+", " ").replaceAll("\\s+", " ").strip();
        return tidy.isEmpty() ? "Unnamed agent" : StringUtils.left(tidy, MAX_NAME);
    }
}
