package com.schematomcp.app;

import com.schematomcp.model.SchemaModel;
import com.schematomcp.model.TableInfo;
import com.schematomcp.plan.Selection;
import com.schematomcp.plan.TableSelection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Builds a {@link Selection} from the CLI {@code --tables}, {@code --hide} and {@code --filter}
 * options once an introspected {@link SchemaModel} is available.
 *
 * <p>The builder starts from {@link Selection#defaults(SchemaModel)} so the default sensitive
 * column hiding is preserved, then applies the requested overrides. Unknown tables and columns
 * are ignored instead of causing an error.</p>
 */
public final class CliSelections {

    private CliSelections() {
    }

    /**
     * Applies CLI selection options on top of the schema defaults.
     *
     * @param model   introspected schema
     * @param tables  table names to expose; when empty every table keeps its default exposure
     * @param hide    {@code table.column} entries whose columns must be hidden
     * @param filter  {@code table.column} entries that should get extra filter tools
     * @return an immutable selection for the schema
     * @throws NullPointerException if {@code model} is {@code null}
     */
    public static Selection apply(SchemaModel model, Set<String> tables, Set<String> hide,
                                  Set<String> filter) {
        Objects.requireNonNull(model, "model must not be null");
        Set<String> exposedTables = clean(tables);
        Map<String, Set<String>> hiddenByTable = groupReferences(hide);
        Map<String, Set<String>> filterByTable = groupReferences(filter);

        Selection defaults = Selection.defaults(model);
        Map<String, TableSelection> selections = new LinkedHashMap<>();
        for (TableInfo table : model.tables()) {
            String name = table.name();
            boolean exposed = exposedTables.isEmpty()
                    ? defaults.isExposed(name) : exposedTables.contains(name);

            Set<String> hidden = new LinkedHashSet<>(defaults.hidden(name));
            hidden.addAll(existingColumns(table, hiddenByTable.getOrDefault(name, Set.of())));

            Set<String> extra = new LinkedHashSet<>(
                    existingColumns(table, filterByTable.getOrDefault(name, Set.of())));

            selections.put(name, new TableSelection(exposed, hidden, extra));
        }
        return new Selection(model.schemaName(), selections);
    }

    private static Set<String> existingColumns(TableInfo table, Set<String> requested) {
        Set<String> columns = new LinkedHashSet<>();
        for (String column : requested) {
            if (hasColumn(table, column)) {
                columns.add(column);
            }
        }
        return columns;
    }

    private static boolean hasColumn(TableInfo table, String column) {
        for (var info : table.columns()) {
            if (info.name().equals(column)) {
                return true;
            }
        }
        return false;
    }

    private static Map<String, Set<String>> groupReferences(Set<String> references) {
        Map<String, Set<String>> grouped = new LinkedHashMap<>();
        for (String reference : clean(references)) {
            int dot = reference.lastIndexOf('.');
            if (dot <= 0 || dot == reference.length() - 1) {
                continue;
            }
            String table = reference.substring(0, dot).trim();
            String column = reference.substring(dot + 1).trim();
            if (table.isEmpty() || column.isEmpty()) {
                continue;
            }
            grouped.computeIfAbsent(table, key -> new LinkedHashSet<>()).add(column);
        }
        return grouped;
    }

    private static Set<String> clean(Set<String> values) {
        Set<String> result = new LinkedHashSet<>();
        if (values == null) {
            return result;
        }
        for (String value : values) {
            if (value != null && !value.isBlank()) {
                result.add(value.trim());
            }
        }
        return result;
    }
}
