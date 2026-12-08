package com.schematomcp.model;

import java.util.List;

/**
 * Immutable description of an index.
 *
 * @param name    index name
 * @param columns indexed columns in key order
 * @param unique  whether the index enforces uniqueness
 */
public record IndexInfo(String name, List<String> columns, boolean unique) {

    /**
     * Creates an immutable index description, replacing a {@code null} list with an empty one.
     */
    public IndexInfo {
        columns = columns == null ? List.of() : List.copyOf(columns);
    }
}
