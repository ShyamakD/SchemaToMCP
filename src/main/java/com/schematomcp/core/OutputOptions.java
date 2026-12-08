package com.schematomcp.core;

/**
 * Options controlling where and how the generated project is written.
 *
 * @param outputDir   target directory for the generated project
 * @param serverName  name of the generated MCP server
 * @param javaPackage base Java package of the generated project
 * @param groupId     Maven group id of the generated project
 * @param overwrite   whether an existing output directory may be replaced
 */
public record OutputOptions(String outputDir, String serverName, String javaPackage, String groupId,
                            boolean overwrite) {
}
