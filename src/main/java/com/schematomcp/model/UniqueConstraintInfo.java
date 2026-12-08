package com.schematomcp.model;

import java.util.List;

/**
 * Immutable description of a unique constraint.
 *
 * @param name    constraint name
 * @param columns constrained columns
 */
public record UniqueConstraintInfo(String name, List<String> columns) {

    /**
     * Creates an immutable unique constraint description, replacing a {@code null} list with an empty one.
     */
    public UniqueConstraintInfo {
        columns = columns == null ? List.of() : List.copyOf(columns);
    }
}
