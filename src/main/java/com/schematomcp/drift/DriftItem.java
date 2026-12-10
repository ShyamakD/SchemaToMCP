package com.schematomcp.drift;

import java.util.Comparator;
import java.util.List;

/**
 * One observed schema difference relevant to generated tools.
 *
 * @param kind          impact category
 * @param table         table name
 * @param column        column name, or {@code null} for table-level changes
 * @param message       short human-readable description
 * @param affectedTools enabled tool names affected by this item
 */
public record DriftItem(DriftKind kind, String table, String column, String message,
                        List<String> affectedTools) {

    /**
     * Stable ordering for drift items: breaking first, then additive, then minor, followed by
     * table, column, message and affected tools.
     */
    public static final Comparator<DriftItem> ORDER = (left, right) -> {
        int kind = Integer.compare(kindRank(left.kind()), kindRank(right.kind()));
        if (kind != 0) {
            return kind;
        }
        int table = String.CASE_INSENSITIVE_ORDER.compare(
                String.valueOf(left.table()), String.valueOf(right.table()));
        if (table != 0) {
            return table;
        }
        if (left.column() == null && right.column() == null) {
            return 0;
        }
        if (left.column() == null) {
            return -1;
        }
        if (right.column() == null) {
            return 1;
        }
        int col = String.CASE_INSENSITIVE_ORDER.compare(left.column(), right.column());
        if (col != 0) {
            return col;
        }
        int msg = String.CASE_INSENSITIVE_ORDER.compare(left.message(), right.message());
        if (msg != 0) {
            return msg;
        }
        return String.join(",", left.affectedTools()).compareTo(
                String.join(",", right.affectedTools()));
    };

    /**
     * Normalizes nullable list fields.
     */
    public DriftItem {
        affectedTools = affectedTools == null ? List.of() : List.copyOf(affectedTools);
    }

    private static int kindRank(DriftKind kind) {
        if (kind == DriftKind.BREAKING) {
            return 0;
        }
        if (kind == DriftKind.ADDITIVE) {
            return 1;
        }
        return 2;
    }
}
