package com.schematomcp.drift;

import com.schematomcp.model.ColumnInfo;
import com.schematomcp.model.ForeignKeyInfo;
import com.schematomcp.model.SchemaModel;
import com.schematomcp.model.TableInfo;
import com.schematomcp.model.ToolDef;
import com.schematomcp.model.ToolKind;
import com.schematomcp.model.ToolPlan;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Pure comparison of schema models against a tool plan.
 */
public final class SchemaDiff {

    private SchemaDiff() {
    }

    /**
     * Compares two schema models and reports drift against the plan.
     *
     * @param before previous snapshot model
     * @param after  current live model
     * @param plan   current tool plan
     * @return drift report (fromSnapshot=true)
     */
    public static DriftReport compare(SchemaModel before, SchemaModel after, ToolPlan plan) {
        Objects.requireNonNull(before, "before");
        Objects.requireNonNull(after, "after");
        Objects.requireNonNull(plan, "plan");
        List<DriftItem> items = new ArrayList<>();
        Map<String, TableInfo> beforeTables = indexTables(before);
        Map<String, TableInfo> afterTables = indexTables(after);

        for (String table : beforeTables.keySet()) {
            if (!afterTables.containsKey(table)) {
                List<String> affected = affectedToolsForTable(plan, table, true);
                DriftKind kind = affected.isEmpty() ? DriftKind.MINOR : DriftKind.BREAKING;
                items.add(new DriftItem(kind, table, null, "table removed", affected));
            }
        }
        for (String table : afterTables.keySet()) {
            if (!beforeTables.containsKey(table)) {
                items.add(new DriftItem(DriftKind.ADDITIVE, table, null, "new table", List.of()));
            }
        }

        for (String table : sortedUnion(beforeTables.keySet(), afterTables.keySet())) {
            if (!beforeTables.containsKey(table) || !afterTables.containsKey(table)) {
                continue;
            }
            TableInfo bTable = beforeTables.get(table);
            TableInfo aTable = afterTables.get(table);
            compareColumns(table, bTable, aTable, plan, items);
            comparePrimaryKey(table, bTable, aTable, plan, items);
            if (!Objects.equals(String.valueOf(bTable.comment()),
                    String.valueOf(aTable.comment()))) {
                items.add(new DriftItem(DriftKind.MINOR, table, null,
                        "table comment changed", List.of()));
            }
        }
        compareForeignKeys(before, after, plan, items);
        items.sort(DriftItem.ORDER);
        return new DriftReport(items, true);
    }

    /**
     * Compares a live schema to the saved plan when no snapshot exists.
     *
     * @param live live schema model
     * @param plan saved tool plan
     * @return drift report (fromSnapshot=false)
     */
    public static DriftReport compareToPlan(SchemaModel live, ToolPlan plan) {
        Objects.requireNonNull(live, "live");
        Objects.requireNonNull(plan, "plan");
        List<DriftItem> items = new ArrayList<>();
        Map<String, TableInfo> liveTables = indexTables(live);
        Set<String> usedTables = new LinkedHashSet<>();
        for (ToolDef tool : enabledTools(plan)) {
            if (tool.table() != null) {
                usedTables.add(tool.table());
            }
            if (tool.relatedTable() != null) {
                usedTables.add(tool.relatedTable());
            }
        }
        for (ToolDef tool : enabledTools(plan)) {
            if (tool.table() != null && !liveTables.containsKey(tool.table())) {
                items.add(new DriftItem(DriftKind.BREAKING, tool.table(), null,
                        "table removed", List.of(tool.name())));
                continue;
            }
            if (tool.relatedTable() != null && !liveTables.containsKey(tool.relatedTable())) {
                items.add(new DriftItem(DriftKind.BREAKING, tool.relatedTable(), null,
                        "table removed", List.of(tool.name())));
            }
        }
        for (ToolDef tool : enabledTools(plan)) {
            TableInfo table = liveTables.get(tool.table());
            if (table == null) {
                continue;
            }
            Map<String, ColumnInfo> cols = indexColumns(table);
            for (String col : usedColumns(tool)) {
                if (!cols.containsKey(col)) {
                    items.add(new DriftItem(DriftKind.BREAKING, tool.table(), col,
                            "column removed", List.of(tool.name())));
                }
            }
        }
        for (String table : liveTables.keySet()) {
            if (!usedTables.contains(table)) {
                items.add(new DriftItem(DriftKind.ADDITIVE, table, null,
                        "new table (not in plan)", List.of()));
            }
        }
        Map<String, DriftItem> merged = new LinkedHashMap<>();
        for (DriftItem item : items) {
            String key = item.kind() + "|" + String.valueOf(item.table()) + "|"
                    + String.valueOf(item.column()) + "|" + item.message();
            DriftItem existing = merged.get(key);
            if (existing == null) {
                merged.put(key, item);
            } else {
                Set<String> tools = new LinkedHashSet<>(existing.affectedTools());
                tools.addAll(item.affectedTools());
                merged.put(key, new DriftItem(existing.kind(), existing.table(),
                        existing.column(), existing.message(),
                        new ArrayList<>(tools)));
            }
        }
        List<DriftItem> out = new ArrayList<>(merged.values());
        out.sort(DriftItem.ORDER);
        return new DriftReport(out, false);
    }

    private static void compareColumns(String table, TableInfo before, TableInfo after,
                                       ToolPlan plan, List<DriftItem> items) {
        Map<String, ColumnInfo> bCols = indexColumns(before);
        Map<String, ColumnInfo> aCols = indexColumns(after);
        for (String col : bCols.keySet()) {
            if (!aCols.containsKey(col)) {
                List<String> affected = affectedToolsForColumn(plan, table, col);
                DriftKind kind = affected.isEmpty() ? DriftKind.MINOR : DriftKind.BREAKING;
                items.add(new DriftItem(kind, table, col, "column removed", affected));
            }
        }
        for (String col : aCols.keySet()) {
            if (!bCols.containsKey(col)) {
                ColumnInfo c = aCols.get(col);
                items.add(new DriftItem(DriftKind.ADDITIVE, table, col,
                        "new column (" + String.valueOf(c.pgType()) + ")", List.of()));
            }
        }
        for (String col : sortedUnion(bCols.keySet(), aCols.keySet())) {
            if (!bCols.containsKey(col) || !aCols.containsKey(col)) {
                continue;
            }
            ColumnInfo bCol = bCols.get(col);
            ColumnInfo aCol = aCols.get(col);
            List<String> affected = affectedToolsForColumn(plan, table, col);
            if (!Objects.equals(String.valueOf(bCol.pgType()),
                    String.valueOf(aCol.pgType()))) {
                DriftKind kind = affected.isEmpty() ? DriftKind.MINOR : DriftKind.BREAKING;
                items.add(new DriftItem(kind, table, col,
                        "type changed from " + String.valueOf(bCol.pgType()) + " to "
                                + String.valueOf(aCol.pgType()), affected));
            } else if (!Objects.equals(bCol.enumValues(), aCol.enumValues())) {
                DriftKind kind = affected.isEmpty() ? DriftKind.MINOR : DriftKind.BREAKING;
                items.add(new DriftItem(kind, table, col, "enum values changed", affected));
            } else {
                if (bCol.nullable() != aCol.nullable()) {
                    items.add(new DriftItem(DriftKind.MINOR, table, col,
                            "nullable changed", List.of()));
                }
                if (bCol.hasDefault() != aCol.hasDefault()) {
                    items.add(new DriftItem(DriftKind.MINOR, table, col,
                            "default changed", List.of()));
                }
                if (!Objects.equals(bCol.maxLength(), aCol.maxLength())) {
                    items.add(new DriftItem(DriftKind.MINOR, table, col,
                            "maxLength changed", List.of()));
                }
                if (!Objects.equals(String.valueOf(bCol.comment()),
                        String.valueOf(aCol.comment()))) {
                    items.add(new DriftItem(DriftKind.MINOR, table, col,
                            "comment changed", List.of()));
                }
            }
        }
    }

    private static void comparePrimaryKey(String table, TableInfo before, TableInfo after,
                                          ToolPlan plan, List<DriftItem> items) {
        List<String> bPk = before.primaryKey() == null ? List.of() : before.primaryKey();
        List<String> aPk = after.primaryKey() == null ? List.of() : after.primaryKey();
        if (Objects.equals(bPk, aPk)) {
            return;
        }
        boolean hasGetByPk = false;
        List<String> affected = new ArrayList<>();
        for (ToolDef tool : enabledTools(plan)) {
            if (Objects.equals(tool.table(), table) && tool.kind() == ToolKind.GET_BY_PK) {
                hasGetByPk = true;
                affected.add(tool.name());
            }
        }
        DriftKind kind = hasGetByPk ? DriftKind.BREAKING : DriftKind.MINOR;
        items.add(new DriftItem(kind, table, null,
                "primary key changed from " + bPk + " to " + aPk, affected));
    }

    private static void compareForeignKeys(SchemaModel before, SchemaModel after,
                                           ToolPlan plan, List<DriftItem> items) {
        Map<String, ForeignKeyInfo> bFks = indexForeignKeys(before);
        Map<String, ForeignKeyInfo> aFks = indexForeignKeys(after);
        for (String key : bFks.keySet()) {
            if (!aFks.containsKey(key)) {
                ForeignKeyInfo fk = bFks.get(key);
                List<String> affected = affectedToolsForFkRemoval(plan, fk);
                DriftKind kind = affected.isEmpty() ? DriftKind.MINOR : DriftKind.BREAKING;
                items.add(new DriftItem(kind, fk.fromTable(), null,
                        "foreign key removed (" + fk.name() + ")", affected));
            }
        }
        for (String key : aFks.keySet()) {
            if (!bFks.containsKey(key)) {
                ForeignKeyInfo fk = aFks.get(key);
                items.add(new DriftItem(DriftKind.ADDITIVE, fk.fromTable(), null,
                        "foreign key added (" + fk.name() + ")", List.of()));
            }
        }
    }

    private static Map<String, TableInfo> indexTables(SchemaModel model) {
        Map<String, TableInfo> out = new LinkedHashMap<>();
        if (model.tables() != null) {
            for (TableInfo t : model.tables()) {
                if (t != null && t.name() != null) {
                    out.put(t.name(), t);
                }
            }
        }
        return out;
    }

    private static Map<String, ColumnInfo> indexColumns(TableInfo table) {
        Map<String, ColumnInfo> out = new LinkedHashMap<>();
        if (table.columns() != null) {
            for (ColumnInfo c : table.columns()) {
                if (c != null && c.name() != null) {
                    out.put(c.name(), c);
                }
            }
        }
        return out;
    }

    private static Map<String, ForeignKeyInfo> indexForeignKeys(SchemaModel model) {
        Map<String, ForeignKeyInfo> out = new LinkedHashMap<>();
        if (model.foreignKeys() != null) {
            for (ForeignKeyInfo fk : model.foreignKeys()) {
                if (fk != null) {
                    out.put(String.valueOf(fk.name()) + "|" + String.valueOf(fk.fromTable()), fk);
                }
            }
        }
        return out;
    }

    private static List<String> affectedToolsForTable(ToolPlan plan, String table,
                                                      boolean includeRelated) {
        Set<String> out = new LinkedHashSet<>();
        for (ToolDef tool : enabledTools(plan)) {
            if (Objects.equals(tool.table(), table)) {
                out.add(tool.name());
            }
            if (includeRelated && Objects.equals(tool.relatedTable(), table)) {
                out.add(tool.name());
            }
        }
        return new ArrayList<>(out);
    }

    private static List<String> affectedToolsForColumn(ToolPlan plan, String table, String col) {
        Set<String> out = new LinkedHashSet<>();
        for (ToolDef tool : enabledTools(plan)) {
            if (!Objects.equals(tool.table(), table)) {
                continue;
            }
            if (tool.outputColumns() != null && tool.outputColumns().contains(col)) {
                out.add(tool.name());
            }
            if (tool.params() != null) {
                for (var p : tool.params()) {
                    if (Objects.equals(p.column(), col)) {
                        out.add(tool.name());
                    }
                }
            }
        }
        return new ArrayList<>(out);
    }

    private static List<String> affectedToolsForFkRemoval(ToolPlan plan, ForeignKeyInfo fk) {
        Set<String> out = new LinkedHashSet<>();
        for (ToolDef tool : enabledTools(plan)) {
            if (Objects.equals(tool.table(), fk.fromTable())
                    && Objects.equals(tool.relatedTable(), fk.toTable())) {
                if (tool.params() != null && paramsMatchFk(tool, fk)) {
                    out.add(tool.name());
                }
            }
        }
        return new ArrayList<>(out);
    }

    private static boolean paramsMatchFk(ToolDef tool, ForeignKeyInfo fk) {
        List<String> fkCols = fk.fromColumns() == null ? List.of() : fk.fromColumns();
        List<String> paramCols = new ArrayList<>();
        if (tool.params() != null) {
            for (var p : tool.params()) {
                if (p.column() != null && fkCols.contains(p.column())) {
                    paramCols.add(p.column());
                }
            }
        }
        return new LinkedHashSet<>(paramCols).equals(new LinkedHashSet<>(fkCols));
    }

    private static Set<String> usedColumns(ToolDef tool) {
        Set<String> out = new LinkedHashSet<>();
        if (tool.outputColumns() != null) {
            out.addAll(tool.outputColumns());
        }
        if (tool.params() != null) {
            for (var p : tool.params()) {
                if (p.column() != null) {
                    out.add(p.column());
                }
            }
        }
        return out;
    }

    private static List<ToolDef> enabledTools(ToolPlan plan) {
        List<ToolDef> out = new ArrayList<>();
        if (plan.tools() != null) {
            for (ToolDef t : plan.tools()) {
                if (t != null && t.enabled()) {
                    out.add(t);
                }
            }
        }
        return out;
    }

    private static List<String> sortedUnion(Set<String> a, Set<String> b) {
        Set<String> all = new LinkedHashSet<>(a);
        all.addAll(b);
        List<String> out = new ArrayList<>(all);
        out.sort(String.CASE_INSENSITIVE_ORDER);
        return out;
    }
}
