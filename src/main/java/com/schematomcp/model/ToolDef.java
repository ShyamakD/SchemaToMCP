package com.schematomcp.model;

import java.util.List;

/**
 * Immutable definition of a single generated MCP tool.
 *
 * @param name             tool name matching {@code ^[a-z][a-z0-9_]{0,63}$}
 * @param title            short human-readable title
 * @param description      longer description shown to MCP clients
 * @param kind             kind of query the tool performs
 * @param table            table the tool reads from
 * @param relatedTable     parent table for foreign-key tools, otherwise {@code null}
 * @param params           parameters in SQL placeholder order, followed by {@code limit}/{@code offset}
 * @param outputColumns    columns returned by the query
 * @param sql              parameterized, read-only SQL
 * @param returnsSingleRow whether the tool returns at most one row
 * @param enabled          whether the tool is exposed by the generated server
 */
public record ToolDef(String name, String title, String description, ToolKind kind, String table,
                      String relatedTable, List<ParamDef> params, List<String> outputColumns, String sql,
                      boolean returnsSingleRow, boolean enabled) {

    /**
     * Creates an immutable tool definition, replacing {@code null} lists with empty ones.
     */
    public ToolDef {
        params = params == null ? List.of() : List.copyOf(params);
        outputColumns = outputColumns == null ? List.of() : List.copyOf(outputColumns);
    }
}
