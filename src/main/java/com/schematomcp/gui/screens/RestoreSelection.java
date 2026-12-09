package com.schematomcp.gui.screens;

import com.schematomcp.model.ColumnInfo;
import com.schematomcp.model.SchemaModel;
import com.schematomcp.model.TableInfo;
import com.schematomcp.plan.Selection;
import com.schematomcp.plan.TableSelection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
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
     * @param saved selection from a reopened plan, may be {@code null}
     * @param model freshly introspected schema
     * @return a selection matching the model, or {@code null} when it cannot be applied
     */
    static Selection applied(Selection saved, SchemaModel model) {
        if (saved == null || model == null) {
            return null;
        }
        Map<String, TableSelection> tables = new LinkedHashMap<>();
        for (TableInfo table : model.tables()) {
            TableSelection requested = saved.forTable(table.name());
            Set<String> columns = new LinkedHashSet<>();
            for (ColumnInfo column : table.columns()) {
                columns.add(column.name());
            }
            tables.put(table.name(), new TableSelection(requested.exposed(),
                    existingOnly(requested.hiddenColumns(), columns),
                    existingOnly(requested.extraFilterColumns(), columns)));
        }
        return new Selection(model.schemaName(), tables);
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
}
