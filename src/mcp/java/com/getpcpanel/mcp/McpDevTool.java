package com.getpcpanel.mcp;

/**
 * Shared constants of the dev MCP tools.
 *
 * <p>The whole {@code com.getpcpanel.mcp} package is only compiled
 * under the {@code mcp} Maven profile ({@code -Dpcpanel.mcp=true}), so the default/native build never
 * contains any of this. On top of that build-level gate, every dev tool bean carries
 * {@code @ApplicationScoped} together with
 * {@code @IfBuildProperty(name = McpDevTool.FLAG, stringValue = "true")}, so its {@code @Tool}
 * methods are wired into the server only when {@value #FLAG} is {@code true} — on in the {@code %dev}
 * profile, off otherwise (see {@code application.properties}).
 *
 * <p>They have an MCP server of their own ({@link #SERVER}, at {@code /mcp-dev}). The one users can switch on, at
 * {@code /mcp}, is {@code com.getpcpanel.agent}.
 */
public final class McpDevTool {
    /** Build-time config flag gating the dev tools. */
    public static final String FLAG = "pcpanel.mcp.dev";

    /** The MCP server the dev tools are on; its path is {@code quarkus.mcp.server.dev.http.root-path}. */
    public static final String SERVER = "dev";

    private McpDevTool() {
    }
}
