package com.schematomcp.gui.diagram;

import com.schematomcp.model.ColumnInfo;
import com.schematomcp.model.ForeignKeyInfo;
import com.schematomcp.model.SchemaModel;
import com.schematomcp.model.TableInfo;
import com.schematomcp.model.UniqueConstraintInfo;
import com.schematomcp.plan.Selection;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Pure builder for Mermaid {@code erDiagram} source text.
 *
 * <p>The builder never touches JavaFX. It emits an entity block per exposed table with one line
 * per visible column, followed by relationship lines for foreign keys whose two tables are both
 * exposed. Hidden columns and unexposed tables are omitted, exactly as required by the schema
 * map screen.</p>
 */
public final class ErDiagramBuilder {

    private ErDiagramBuilder() {
    }

    /**
     * Builds Mermaid {@code erDiagram} source for the given model and selection.
     *
     * @param model     introspected schema, or {@code null} for an empty diagram
     * @param selection exposed tables and hidden columns, or {@code null} to expose everything
     * @return Mermaid source without a trailing newline; just {@code erDiagram} when no table is
     *         exposed
     */
    public static String build(SchemaModel model, Selection selection) {
        List<String> lines = new ArrayList<>();
        lines.add("erDiagram");
        if (model == null) {
            return String.join("\n", lines);
        }

        Set<String> exposed = new LinkedHashSet<>();
        for (TableInfo table : model.tables()) {
            if (selection != null && !selection.isExposed(table.name())) {
                continue;
            }
            exposed.add(table.name());
            List<ColumnInfo> columns = new ArrayList<>(table.columns());
            columns.sort(Comparator.comparingInt(ColumnInfo::ordinal));

            List<String> visible = new ArrayList<>();
            Set<String> hidden = selection == null ? Set.of() : selection.hidden(table.name());
            for (ColumnInfo column : columns) {
                if (hidden.contains(column.name())) {
                    continue;
                }
                visible.add(columnLine(model, table, column));
            }

            if (visible.isEmpty()) {
                lines.add("    " + sanitize(table.name()));
            } else {
                lines.add("    " + sanitize(table.name()) + " {");
                lines.addAll(visible);
                lines.add("    }");
            }
        }

        List<ForeignKeyInfo> foreignKeys = new ArrayList<>(model.foreignKeys());
        foreignKeys.sort(Comparator.comparing(ForeignKeyInfo::name,
                Comparator.nullsLast(String::compareTo)));
        for (ForeignKeyInfo foreignKey : foreignKeys) {
            if (!exposed.contains(foreignKey.fromTable())
                    || !exposed.contains(foreignKey.toTable())) {
                continue;
            }
            String label = foreignKey.fromColumns().stream()
                    .map(ErDiagramBuilder::sanitize)
                    .collect(Collectors.joining("_"));
            lines.add("    " + sanitize(foreignKey.toTable()) + " ||--o{ "
                    + sanitize(foreignKey.fromTable()) + " : " + label);
        }

        return String.join("\n", lines);
    }

    /**
     * Makes a name safe for Mermaid.
     *
     * <p>Every character outside {@code [A-Za-z0-9_]} becomes an underscore. An empty name, or a
     * name whose sanitized form starts with a digit, is prefixed with {@code t_}.</p>
     *
     * @param name name to sanitize, may be {@code null}
     * @return a non-empty sanitized identifier
     */
    public static String sanitize(String name) {
        if (name == null || name.isEmpty()) {
            return "t_";
        }
        StringBuilder sanitized = new StringBuilder(name.length() + 2);
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            sanitized.append(isAllowed(c) ? c : '_');
        }
        if (Character.isDigit(sanitized.charAt(0))) {
            sanitized.insert(0, "t_");
        }
        return sanitized.toString();
    }

    private static String columnLine(SchemaModel model, TableInfo table, ColumnInfo column) {
        String name = column.name();
        List<String> keys = new ArrayList<>(3);
        if (table.primaryKey().contains(name)) {
            keys.add("PK");
        }
        if (isForeignKeyColumn(model, table.name(), name)) {
            keys.add("FK");
        }
        if (isSoleUniqueColumn(table, name)) {
            keys.add("UK");
        }
        StringBuilder line = new StringBuilder("        ")
                .append(sanitize(column.pgType()))
                .append(' ')
                .append(sanitize(name));
        if (!keys.isEmpty()) {
            line.append(' ').append(String.join(", ", keys));
        }
        return line.toString();
    }

    private static boolean isForeignKeyColumn(SchemaModel model, String table, String column) {
        for (ForeignKeyInfo foreignKey : model.foreignKeys()) {
            if (table.equals(foreignKey.fromTable())
                    && foreignKey.fromColumns().contains(column)) {
                return true;
            }
        }
        return false;
    }

    private static boolean isSoleUniqueColumn(TableInfo table, String column) {
        for (UniqueConstraintInfo unique : table.uniqueConstraints()) {
            if (unique.columns().size() == 1 && unique.columns().get(0).equals(column)) {
                return true;
            }
        }
        return false;
    }

    private static boolean isAllowed(char c) {
        return (c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9')
                || c == '_';
    }
}
