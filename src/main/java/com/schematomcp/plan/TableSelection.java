package com.schematomcp.plan;

import java.util.Set;

/**
 * Immutable per-table selection choices.
 *
 * @param exposed           whether the table is part of the generated server
 * @param hiddenColumns     columns that are never selected or returned
 * @param extraFilterColumns additional columns for which {@code LIST_BY_COLUMN} tools are generated
 */
public record TableSelection(boolean exposed, Set<String> hiddenColumns, Set<String> extraFilterColumns) {

    /**
     * Creates an immutable selection, replacing {@code null} sets with empty ones.
     */
    public TableSelection {
        hiddenColumns = hiddenColumns == null ? Set.of() : Set.copyOf(hiddenColumns);
        extraFilterColumns = extraFilterColumns == null ? Set.of() : Set.copyOf(extraFilterColumns);
    }
}
