package com.schematomcp.testclient;

import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * A tool advertised by a generated MCP server's {@code tools/list} response.
 *
 * @param name        tool name used in {@code tools/call}
 * @param title       optional display title, or {@code null} when the server omits it
 * @param description optional description, or {@code null} when the server omits it
 * @param inputSchema JSON schema describing the tool arguments
 */
public record ToolInfo(String name, String title, String description, ObjectNode inputSchema) {
}
