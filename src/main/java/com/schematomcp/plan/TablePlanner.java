package com.schematomcp.plan;

import com.schematomcp.model.ColumnInfo;
import com.schematomcp.model.ForeignKeyInfo;
import com.schematomcp.model.ParamDef;
import com.schematomcp.model.ResolvedType;
import com.schematomcp.model.SchemaModel;
import com.schematomcp.model.TableInfo;
import com.schematomcp.model.ToolDef;
import com.schematomcp.model.ToolKind;
import com.schematomcp.types.TypeResolver;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Plans all tools for a single exposed table following the ordering and conditions of
 * section 9.2 of the specification.
 *
 * <p>This class is package-private and stateless; {@link ToolPlanner} drives it once per
 * table. Tool names are registered into a shared taken-name set so collisions across tables
 * are resolved deterministically.</p>
 */
final class TablePlanner {

    private static final ResolvedType INTEGER_TYPE =
            new ResolvedType("Integer", "integer", null, "setInt", false);

    private TablePlanner() {
    }

    /**
     * Appends the tools for one table in kind order.
     *
     * @param model      full schema model
     * @param selection  user selection
     * @param table      table to plan
     * @param out        destination list, appended in order
     * @param warnings   destination warning list
     * @param takenNames tool names already assigned across the plan
     */
    static void planTable(SchemaModel model, Selection selection, TableInfo table,
                          List<ToolDef> out, List<String> warnings, Set<String> takenNames) {
        TableSelection tableSelection = selection.forTable(table.name());
        String schema = selection.schemaName();
        String entity = NamingStrategy.singularize(table.name());
        String plural = NamingStrategy.listName(table.name());

        List<ColumnInfo> visible = new ArrayList<>();
        for (ColumnInfo column : table.columns()) {
            if (!tableSelection.hiddenColumns().contains(column.name())) {
                visible.add(column);
            }
        }
        List<String> visibleNames = visible.stream().map(ColumnInfo::name).toList();
        Map<String, ColumnInfo> byName = table.columns().stream()
                .collect(Collectors.toMap(ColumnInfo::name, Function.identity(), (a, b) -> a,
                        LinkedHashMap::new));
        List<String> order = TableFacts.orderColumns(table, visibleNames);

        if (table.primaryKey().isEmpty()) {
            warnings.add("Table '" + table.name()
                    + "' has no primary key; ORDER BY uses the first exposed column.");
        }

        addGetByPk(table, schema, entity, visibleNames, byName, out, warnings, takenNames);
        addGetByUnique(table, schema, entity, visibleNames, byName, out, warnings, takenNames);
        addList(table, schema, entity, plural, order, visibleNames, out, warnings, takenNames);
        addListByFk(model, selection, table, schema, entity, plural, order, visibleNames,
                byName, out, warnings, takenNames);
        Set<String> fkColumns = new TreeSet<>();
        for (ForeignKeyInfo foreignKey : TableFacts.foreignKeysFrom(model, table.name())) {
            fkColumns.addAll(foreignKey.fromColumns());
        }
        addListByColumn(table, tableSelection, schema, entity, plural, order, visibleNames,
                fkColumns, byName, out, warnings, takenNames);
    }

    private static void addGetByPk(TableInfo table, String schema, String entity,
                                   List<String> visibleNames, Map<String, ColumnInfo> byName,
                                   List<ToolDef> out, List<String> warnings, Set<String> taken) {
        List<String> pk = table.primaryKey();
        if (pk.isEmpty() || !visibleNames.containsAll(pk)) {
            return;
        }
        List<ParamDef> params = new ArrayList<>();
        for (String columnName : pk) {
            params.add(columnParam(byName.get(columnName), entity));
        }
        String name = register("get_" + entity + "_by_" + String.join("_and_", pk), table.name(),
                taken, warnings);
        String sql = QueryBuilder.select(schema, table.name(), visibleNames, pk, List.of(), false);
        out.add(new ToolDef(name,
                DescriptionBuilder.getByPkTitle(entity, pk),
                DescriptionBuilder.getByPkDescription(entity, pk, visibleNames, table.comment()),
                ToolKind.GET_BY_PK, table.name(), null, params, visibleNames, sql, true, true));
    }

    private static void addGetByUnique(TableInfo table, String schema, String entity,
                                       List<String> visibleNames, Map<String, ColumnInfo> byName,
                                       List<ToolDef> out, List<String> warnings, Set<String> taken) {
        for (String columnName : TableFacts.singleUniqueColumns(table)) {
            ColumnInfo column = byName.get(columnName);
            if (column == null || !visibleNames.contains(columnName)
                    || table.primaryKey().contains(columnName)
                    || !TypeResolver.resolve(column).filterable()) {
                continue;
            }
            List<ParamDef> params = List.of(columnParam(column, entity));
            String name = register("get_" + entity + "_by_" + columnName, table.name(), taken,
                    warnings);
            String sql = QueryBuilder.select(schema, table.name(), visibleNames,
                    List.of(columnName), List.of(), false);
            out.add(new ToolDef(name,
                    DescriptionBuilder.getByUniqueTitle(entity, columnName),
                    DescriptionBuilder.getByUniqueDescription(entity, columnName, visibleNames),
                    ToolKind.GET_BY_UNIQUE, table.name(), null, params, visibleNames, sql, true,
                    true));
        }
    }

    private static void addList(TableInfo table, String schema, String entity, String plural,
                                List<String> order, List<String> visibleNames, List<ToolDef> out,
                                List<String> warnings, Set<String> taken) {
        String name = register("list_" + plural, table.name(), taken, warnings);
        String sql = QueryBuilder.select(schema, table.name(), visibleNames, List.of(), order, true);
        out.add(new ToolDef(name,
                DescriptionBuilder.listTitle(plural),
                DescriptionBuilder.listDescription(plural, order),
                ToolKind.LIST, table.name(), null, pageParams(), visibleNames, sql, false, true));
    }

    private static void addListByFk(SchemaModel model, Selection selection, TableInfo table,
                                    String schema, String entity, String plural, List<String> order,
                                    List<String> visibleNames, Map<String, ColumnInfo> byName,
                                    List<ToolDef> out, List<String> warnings, Set<String> taken) {
        List<ForeignKeyInfo> foreignKeys = new ArrayList<>(TableFacts.foreignKeysFrom(model, table.name()));
        foreignKeys.sort(Comparator.comparing(TableFacts::fkKey));
        for (ForeignKeyInfo foreignKey : foreignKeys) {
            if (!selection.isExposed(foreignKey.toTable())
                    || !visibleNames.containsAll(foreignKey.fromColumns())) {
                continue;
            }
            List<ParamDef> params = new ArrayList<>();
            for (String columnName : foreignKey.fromColumns()) {
                params.add(columnParam(byName.get(columnName), entity));
            }
            params.addAll(pageParams());
            String name = register(
                    "list_" + plural + "_by_" + String.join("_and_", foreignKey.fromColumns()),
                    table.name(), taken, warnings);
            String sql = QueryBuilder.select(schema, table.name(), visibleNames,
                    foreignKey.fromColumns(), order, true);
            String parentEntity = NamingStrategy.singularize(foreignKey.toTable());
            out.add(new ToolDef(name,
                    DescriptionBuilder.listByFkTitle(plural, foreignKey.fromColumns()),
                    DescriptionBuilder.listByFkDescription(plural, parentEntity,
                            foreignKey.fromColumns()),
                    ToolKind.LIST_BY_FK, table.name(), foreignKey.toTable(), params, visibleNames,
                    sql, false, true));
        }
    }

    private static void addListByColumn(TableInfo table, TableSelection tableSelection,
                                        String schema, String entity, String plural,
                                        List<String> order, List<String> visibleNames,
                                        Set<String> fkColumns, Map<String, ColumnInfo> byName,
                                        List<ToolDef> out, List<String> warnings,
                                        Set<String> taken) {
        for (String columnName : listByColumnCandidates(table, tableSelection, visibleNames,
                fkColumns, byName)) {
            ColumnInfo column = byName.get(columnName);
            List<ParamDef> params = new ArrayList<>();
            params.add(columnParam(column, entity));
            params.addAll(pageParams());
            String name = register("list_" + plural + "_by_" + columnName, table.name(), taken,
                    warnings);
            String sql = QueryBuilder.select(schema, table.name(), visibleNames,
                    List.of(columnName), order, true);
            out.add(new ToolDef(name,
                    DescriptionBuilder.listByColumnTitle(plural, columnName),
                    DescriptionBuilder.listByColumnDescription(plural, column),
                    ToolKind.LIST_BY_COLUMN, table.name(), null, params, visibleNames, sql, false,
                    true));
        }
    }

    private static List<String> listByColumnCandidates(TableInfo table,
                                                       TableSelection tableSelection,
                                                       List<String> visibleNames,
                                                       Set<String> fkColumns,
                                                       Map<String, ColumnInfo> byName) {
        Set<String> candidates = new TreeSet<>();
        for (String columnName : visibleNames) {
            ColumnInfo column = byName.get(columnName);
            if (column == null || table.primaryKey().contains(columnName)
                    || TableFacts.isSingleUnique(table, columnName)
                    || fkColumns.contains(columnName)
                    || !TypeResolver.resolve(column).filterable()) {
                continue;
            }
            boolean eligible = TableFacts.isLeadingNonUniqueIndex(table, columnName)
                    || !column.enumValues().isEmpty()
                    || "bool".equalsIgnoreCase(column.pgType())
                    || tableSelection.extraFilterColumns().contains(columnName);
            if (eligible) {
                candidates.add(columnName);
            }
        }
        return new ArrayList<>(candidates);
    }

    private static ParamDef columnParam(ColumnInfo column, String entity) {
        return new ParamDef(column.name(), column.name(), TypeResolver.resolve(column), true,
                DescriptionBuilder.paramDescription(column, entity), null, null, null);
    }

    private static List<ParamDef> pageParams() {
        return List.of(
                new ParamDef("limit", null, INTEGER_TYPE, false,
                        "Maximum number of rows to return (1-100).", 1, 100, 25),
                new ParamDef("offset", null, INTEGER_TYPE, false,
                        "Number of rows to skip before returning results.", 0, 100000, 0));
    }

    private static String register(String rawName, String tableName, Set<String> taken,
                                   List<String> warnings) {
        String base = NamingStrategy.toToolName(rawName);
        String name = base;
        if (taken.contains(name)) {
            name = NamingStrategy.uniqueName(name, taken);
            if (name.length() > 64) {
                name = NamingStrategy.toToolName(name);
            }
            int guard = 0;
            while (taken.contains(name) && guard++ < 10_000) {
                name = NamingStrategy.uniqueName(name, taken);
                if (name.length() > 64) {
                    name = NamingStrategy.toToolName(name);
                }
            }
            warnings.add("Tool name '" + base + "' for table '" + tableName
                    + "' was already used; renamed to '" + name + "'.");
        }
        taken.add(name);
        return name;
    }
}
