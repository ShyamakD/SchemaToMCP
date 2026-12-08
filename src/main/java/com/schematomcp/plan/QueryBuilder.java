package com.schematomcp.plan;

import java.util.ArrayList;
import java.util.List;

/**
 * Builds parameterized, read-only SQL for planned tools.
 *
 * <p>Identifiers are always double-quoted and values are always bound through placeholders, never
 * interpolated into the SQL text.</p>
 */
public final class QueryBuilder {

    private QueryBuilder() {
    }

    /**
     * Quotes a SQL identifier, doubling any embedded double quotes.
     *
     * @param id identifier to quote
     * @return the quoted identifier
     */
    public static String quoteIdent(String id) {
        if (id == null) {
            throw new IllegalArgumentException("identifier must not be null");
        }
        return "\"" + id.replace("\"", "\"\"") + "\"";
    }

    /**
     * Returns a schema-qualified, quoted table reference such as {@code "public"."orders"}.
     *
     * @param schema schema name
     * @param table  table name
     * @return the qualified table reference
     */
    public static String qualified(String schema, String table) {
        return quoteIdent(schema) + "." + quoteIdent(table);
    }

    /**
     * Builds a multi-line SELECT statement without a trailing newline.
     *
     * @param schema        schema name
     * @param table         table name
     * @param columns       selected columns; never empty for a valid tool
     * @param whereColumns  columns used in equality predicates; may be empty
     * @param orderColumns  columns used in {@code ORDER BY}; may be empty
     * @param paged         whether to append {@code LIMIT ? OFFSET ?}
     * @return the SQL statement
     */
    public static String select(String schema, String table, List<String> columns, List<String> whereColumns,
                                List<String> orderColumns, boolean paged) {
        List<String> lines = new ArrayList<>();
        lines.add("SELECT " + quotedList(columns));
        lines.add("FROM " + qualified(schema, table));
        if (whereColumns != null && !whereColumns.isEmpty()) {
            List<String> predicates = new ArrayList<>(whereColumns.size());
            for (String column : whereColumns) {
                predicates.add(quoteIdent(column) + " = ?");
            }
            lines.add("WHERE " + String.join(" AND ", predicates));
        }
        if (orderColumns != null && !orderColumns.isEmpty()) {
            lines.add("ORDER BY " + quotedList(orderColumns));
        }
        if (paged) {
            lines.add("LIMIT ? OFFSET ?");
        }
        return String.join("\n", lines);
    }

    private static String quotedList(List<String> identifiers) {
        if (identifiers == null || identifiers.isEmpty()) {
            return "";
        }
        List<String> quoted = new ArrayList<>(identifiers.size());
        for (String identifier : identifiers) {
            quoted.add(quoteIdent(identifier));
        }
        return String.join(", ", quoted);
    }
}
