package com.schematomcp.model;

import java.util.List;

/**
 * Immutable description of a single base table.
 *
 * @param name              table name
 * @param comment           table comment, or {@code null} when absent
 * @param columns           columns in ordinal order
 * @param primaryKey        primary key column names; empty when the table has no primary key
 * @param uniqueConstraints single and composite unique constraints
 * @param indexes           indexes defined on the table
 * @param estimatedRows     estimated row count, or {@code -1} when unknown
 */
public record TableInfo(String name, String comment, List<ColumnInfo> columns, List<String> primaryKey,
                        List<UniqueConstraintInfo> uniqueConstraints, List<IndexInfo> indexes,
                        long estimatedRows) {

    /**
     * Creates an immutable table description, replacing {@code null} lists with empty ones.
     */
    public TableInfo {
        columns = columns == null ? List.of() : List.copyOf(columns);
        primaryKey = primaryKey == null ? List.of() : List.copyOf(primaryKey);
        uniqueConstraints = uniqueConstraints == null ? List.of() : List.copyOf(uniqueConstraints);
        indexes = indexes == null ? List.of() : List.copyOf(indexes);
    }
}
