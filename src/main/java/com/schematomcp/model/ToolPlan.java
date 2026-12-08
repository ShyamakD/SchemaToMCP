package com.schematomcp.model;

import java.util.List;

/**
 * Immutable result of planning the tools for a schema selection.
 *
 * @param serverName  name of the MCP server to generate
 * @param javaPackage base Java package of the generated project
 * @param tools       planned tools in deterministic order
 * @param warnings    planner warnings that do not prevent generation
 */
public record ToolPlan(String serverName, String javaPackage, List<ToolDef> tools, List<String> warnings) {

    /**
     * Creates an immutable plan, replacing {@code null} lists with empty ones.
     */
    public ToolPlan {
        tools = tools == null ? List.of() : List.copyOf(tools);
        warnings = warnings == null ? List.of() : List.copyOf(warnings);
    }
}
