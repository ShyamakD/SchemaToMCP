package com.schematomcp.model;

import java.util.List;

/**
 * Immutable description of a (possibly composite) foreign key.
 *
 * @param name        constraint name
 * @param fromTable   referencing table
 * @param fromColumns referencing columns
 * @param toTable     referenced table
 * @param toColumns   referenced columns
 */
public record ForeignKeyInfo(String name, String fromTable, List<String> fromColumns, String toTable,
                             List<String> toColumns) {

    /**
     * Creates an immutable foreign key description, replacing {@code null} lists with empty ones.
     */
    public ForeignKeyInfo {
        fromColumns = fromColumns == null ? List.of() : List.copyOf(fromColumns);
        toColumns = toColumns == null ? List.of() : List.copyOf(toColumns);
    }
}
