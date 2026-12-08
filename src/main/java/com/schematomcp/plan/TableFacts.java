package com.schematomcp.plan;

import com.schematomcp.model.ForeignKeyInfo;
import com.schematomcp.model.IndexInfo;
import com.schematomcp.model.SchemaModel;
import com.schematomcp.model.TableInfo;
import com.schematomcp.model.UniqueConstraintInfo;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

/**
 * Read-only helpers that inspect a {@link TableInfo} for planning decisions.
 *
 * <p>These predicates keep {@link TablePlanner} focused on assembling tools and are shared by
 * the ordering, uniqueness and eligibility rules of section 9.2.</p>
 */
final class TableFacts {

    private TableFacts() {
    }

    /**
     * Chooses the {@code ORDER BY} columns: the primary key, or the first visible column.
     *
     * @param table        table being planned
     * @param visibleNames exposed column names in ordinal order
     * @return ordered column names, possibly empty
     */
    static List<String> orderColumns(TableInfo table, List<String> visibleNames) {
        if (!table.primaryKey().isEmpty()) {
            return table.primaryKey();
        }
        return visibleNames.isEmpty() ? List.of() : List.of(visibleNames.get(0));
    }

    /**
     * Collects single-column unique columns from both constraints and unique indexes.
     *
     * @param table table being inspected
     * @return sorted, de-duplicated column names
     */
    static Set<String> singleUniqueColumns(TableInfo table) {
        Set<String> columns = new TreeSet<>();
        for (UniqueConstraintInfo constraint : table.uniqueConstraints()) {
            if (constraint.columns().size() == 1) {
                columns.add(constraint.columns().get(0));
            }
        }
        for (IndexInfo index : table.indexes()) {
            if (index.unique() && index.columns().size() == 1) {
                columns.add(index.columns().get(0));
            }
        }
        return columns;
    }

    /**
     * Tests whether a column is covered by a single-column unique constraint or unique index.
     *
     * @param table      table being inspected
     * @param columnName candidate column
     * @return {@code true} when the column is unique on its own
     */
    static boolean isSingleUnique(TableInfo table, String columnName) {
        for (UniqueConstraintInfo constraint : table.uniqueConstraints()) {
            if (constraint.columns().size() == 1 && constraint.columns().get(0).equals(columnName)) {
                return true;
            }
        }
        for (IndexInfo index : table.indexes()) {
            if (index.unique() && index.columns().size() == 1
                    && index.columns().get(0).equals(columnName)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Tests whether a column is the leading column of a non-unique index.
     *
     * @param table      table being inspected
     * @param columnName candidate column
     * @return {@code true} when a matching non-unique index exists
     */
    static boolean isLeadingNonUniqueIndex(TableInfo table, String columnName) {
        for (IndexInfo index : table.indexes()) {
            if (!index.unique() && !index.columns().isEmpty()
                    && index.columns().get(0).equals(columnName)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Returns all foreign keys whose referencing table is {@code tableName}.
     *
     * @param model     schema model
     * @param tableName referencing table
     * @return mutable list in model order
     */
    static List<ForeignKeyInfo> foreignKeysFrom(SchemaModel model, String tableName) {
        List<ForeignKeyInfo> result = new ArrayList<>();
        for (ForeignKeyInfo foreignKey : model.foreignKeys()) {
            if (tableName.equals(foreignKey.fromTable())) {
                result.add(foreignKey);
            }
        }
        return result;
    }

    /**
     * Builds the deterministic sort key for a foreign key.
     *
     * @param foreignKey foreign key
     * @return key combining the from-columns and the constraint name
     */
    static String fkKey(ForeignKeyInfo foreignKey) {
        return String.join("_and_", foreignKey.fromColumns()) + "|" + foreignKey.name();
    }
}
