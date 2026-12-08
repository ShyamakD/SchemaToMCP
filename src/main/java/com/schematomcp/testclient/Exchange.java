package com.schematomcp.testclient;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * One JSON-RPC round trip with a generated MCP server.
 *
 * @param requestJson  serialized JSON-RPC request body
 * @param responseJson raw response body; empty when the server sent no body
 * @param response     parsed response node, or a missing node for an empty response
 * @param millis       round-trip time in milliseconds
 * @param httpStatus   HTTP status code returned by the server
 */
public record Exchange(String requestJson, String responseJson, JsonNode response, long millis,
                       int httpStatus) {
}
