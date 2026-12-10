package com.schematomcp.plan;

import com.schematomcp.model.ColumnInfo;
import com.schematomcp.model.SchemaModel;
import com.schematomcp.model.TableInfo;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Immutable selection of exposed tables and columns.
 *
 * @param schemaName schema the selection applies to
 * @param tables     per-table selections keyed by table name
 */
public record Selection(String schemaName, Map<String, TableSelection> tables) {

    private static final Pattern SENSITIVE_COLUMN =
            Pattern.compile("(?i).*(password|passwd|secret|token|api_key|ssn|salt|hash).*");

    /**
     * Creates an immutable selection, replacing a {@code null} map with an empty one.
     */
    public Selection {
        tables = tables == null
                ? Map.of()
                : Collections.unmodifiableMap(new LinkedHashMap<>(tables));
    }

    /**
     * Returns whether a column name is considered sensitive.
     *
     * @param columnName column name to test
     * @return {@code true} when the name matches the sensitive pattern
     */
    public static boolean isSensitive(String columnName) {
        return columnName != null && SENSITIVE_COLUMN.matcher(columnName).matches();
    }

    /**
     * Builds the default selection for a schema: every table is exposed and columns whose names
     * look sensitive (passwords, tokens, hashes, ...) are hidden.
     *
     * @param model introspected schema
     * @return default selection for the schema
     */
    public static Selection defaults(SchemaModel model) {
        Map<String, TableSelection> tables = new LinkedHashMap<>();
        if (model != null) {
            for (TableInfo table : model.tables()) {
                Set<String> hidden = new LinkedHashSet<>();
                for (ColumnInfo column : table.columns()) {
                    String name = column.name();
                    if (isSensitive(name)) {
                        hidden.add(name);
                    }
                }
                tables.put(table.name(), new TableSelection(true, hidden, Set.of()));
            }
        }
        String schemaName = model == null ? null : model.schemaName();
        return new Selection(schemaName, tables);
    }

    /**
     * Returns the selection for a table, defaulting to an exposed table with no hidden or extra
     * filter columns when the table is not mentioned.
     *
     * @param table table name
     * @return the table selection; never {@code null}
     */
    public TableSelection forTable(String table) {
        TableSelection selection = table == null ? null : tables.get(table);
        return selection == null ? new TableSelection(true, Set.of(), Set.of()) : selection;
    }

    /**
     * Returns whether a table is exposed; unknown tables are exposed by default.
     *
     * @param table table name
     * @return {@code true} when the table should be part of the generated server
     */
    public boolean isExposed(String table) {
        return forTable(table).exposed();
    }

    /**
     * Returns the hidden columns for a table; unknown tables have none.
     *
     * @param table table name
     * @return immutable set of hidden column names
     */
    public Set<String> hidden(String table) {
        return forTable(table).hiddenColumns();
    }
}
