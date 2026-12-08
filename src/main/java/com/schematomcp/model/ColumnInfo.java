package com.schematomcp.model;

import java.util.List;

/**
 * Immutable description of a single table column.
 *
 * @param name        column name
 * @param ordinal     one-based ordinal position
 * @param pgType      PostgreSQL type name, for example {@code int4} or {@code _text}
 * @param jdbcType    {@link java.sql.Types} constant reported by the driver
 * @param nullable    whether the column accepts {@code null}
 * @param hasDefault  whether the column has a default value
 * @param maxLength   declared length for character types, or {@code null}
 * @param comment     column comment, or {@code null} when absent
 * @param enumValues  labels of an enum type; empty for non-enum columns
 */
public record ColumnInfo(String name, int ordinal, String pgType, int jdbcType, boolean nullable,
                         boolean hasDefault, Integer maxLength, String comment, List<String> enumValues) {

    /**
     * Creates an immutable column description, replacing a {@code null} enum list with an empty one.
     */
    public ColumnInfo {
        enumValues = enumValues == null ? List.of() : List.copyOf(enumValues);
    }
}
