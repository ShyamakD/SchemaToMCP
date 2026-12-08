package com.schematomcp.plan;

/**
 * Naming options applied to a generated tool plan.
 *
 * @param serverName name of the generated MCP server
 * @param javaPackage base Java package for the generated sources
 */
public record PlannerOptions(String serverName, String javaPackage) {
}
