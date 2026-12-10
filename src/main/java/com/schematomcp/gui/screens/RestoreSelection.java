package com.schematomcp.gui.screens;

import com.schematomcp.model.ColumnInfo;
import com.schematomcp.model.SchemaModel;
import com.schematomcp.model.TableInfo;
import com.schematomcp.plan.Selection;
import com.schematomcp.plan.TableSelection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Adapts a saved selection to a freshly introspected schema.
 *
 * <p>Tables and columns that no longer exist are dropped so an old selection can be reused
 * without referring to objects the connected database no longer has.</p>
 */
final class RestoreSelection {

    private RestoreSelection() {
    }

    /**
     * Returns the saved selection limited to the tables and columns present in the model.
     *
     * <p>Tables the saved plan never saw are exposed, but their sensitive-looking columns are
     * hidden. For a table that was part of the saved selection, sensitive columns added since the
     * snapshot are hidden as well.</p>
     *
     * @param saved    selection from a reopened plan, may be {@code null}
     * @param model    freshly introspected schema
     * @param snapshot schema snapshot stored with the project, or empty when absent
     * @return a selection matching the model, or {@code null} when it cannot be applied
     */
    static Selection applied(Selection saved, SchemaModel model, Optional<SchemaModel> snapshot) {
        if (saved == null || model == null) {
            return null;
        }
        Map<String, Set<String>> snapshotColumns = snapshotColumns(snapshot);
        Map<String, TableSelection> tables = new LinkedHashMap<>();
        for (TableInfo table : model.tables()) {
            Set<String> columns = new LinkedHashSet<>();
            for (ColumnInfo column : table.columns()) {
                columns.add(column.name());
            }
            TableSelection requested = saved.tables().get(table.name());
            if (!saved.tables().containsKey(table.name()) || requested == null) {
                tables.put(table.name(),
                        new TableSelection(true, sensitiveOnly(columns), Set.of()));
                continue;
            }
            Set<String> hidden = existingOnly(requested.hiddenColumns(), columns);
            Set<String> known = snapshotColumns.get(table.name());
            if (known != null) {
                for (String column : columns) {
                    if (Selection.isSensitive(column) && !known.contains(column)) {
                        hidden.add(column);
                    }
                }
            }
            tables.put(table.name(), new TableSelection(requested.exposed(), hidden,
                    existingOnly(requested.extraFilterColumns(), columns)));
        }
        return new Selection(model.schemaName(), tables);
    }

    /**
     * Adapts a live selection to a schema that changed underneath it.
     *
     * <p>This reuses {@link #applied(Selection, SchemaModel, Optional)} with the previous model
     * as the snapshot: choices for existing tables and columns are kept, objects that disappeared
     * are dropped, new tables are exposed with sensitive-looking columns hidden, and sensitive
     * columns added to an existing table are hidden as well.</p>
     *
     * @param current  selection made against {@code oldModel}, may be {@code null}
     * @param oldModel schema the current selection was built from
     * @param newModel freshly introspected live schema
     * @return a selection matching {@code newModel}, or {@code null} when it cannot be adapted
     */
    static Selection adapted(Selection current, SchemaModel oldModel, SchemaModel newModel) {
        if (newModel == null) {
            return null;
        }
        return applied(current, newModel, Optional.ofNullable(oldModel));
    }

    private static Set<String> sensitiveOnly(Set<String> columns) {
        Set<String> hidden = new LinkedHashSet<>();
        for (String column : columns) {
            if (Selection.isSensitive(column)) {
                hidden.add(column);
            }
        }
        return hidden;
    }

    private static Set<String> existingOnly(Set<String> names, Set<String> columns) {
        Set<String> kept = new LinkedHashSet<>();
        for (String name : names) {
            if (columns.contains(name)) {
                kept.add(name);
            }
        }
        return kept;
    }

    private static Map<String, Set<String>> snapshotColumns(Optional<SchemaModel> snapshot) {
        Map<String, Set<String>> out = new LinkedHashMap<>();
        if (snapshot == null || snapshot.isEmpty()) {
            return out;
        }
        SchemaModel model = snapshot.get();
        if (model.tables() == null) {
            return out;
        }
        for (TableInfo table : model.tables()) {
            if (table == null || table.name() == null) {
                continue;
            }
            Set<String> columns = new LinkedHashSet<>();
            if (table.columns() != null) {
                for (ColumnInfo column : table.columns()) {
                    if (column != null && column.name() != null) {
                        columns.add(column.name());
                    }
                }
            }
            out.put(table.name(), columns);
        }
        return out;
    }
}
