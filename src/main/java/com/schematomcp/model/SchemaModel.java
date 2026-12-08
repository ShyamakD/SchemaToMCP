package com.schematomcp.model;

import java.util.List;

/**
 * Immutable snapshot of an introspected database schema.
 *
 * @param databaseProductVersion the server version string reported by the JDBC driver
 * @param schemaName             the introspected schema name
 * @param tables                 base tables sorted by name
 * @param foreignKeys            all foreign keys discovered in the schema
 */
public record SchemaModel(String databaseProductVersion, String schemaName, List<TableInfo> tables,
                          List<ForeignKeyInfo> foreignKeys) {

    /**
     * Creates an immutable model, replacing {@code null} lists with empty ones.
     */
    public SchemaModel {
        tables = tables == null ? List.of() : List.copyOf(tables);
        foreignKeys = foreignKeys == null ? List.of() : List.copyOf(foreignKeys);
    }
}
