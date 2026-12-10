package com.schematomcp.drift;

import static org.assertj.core.api.Assertions.assertThat;

import com.schematomcp.model.ColumnInfo;
import com.schematomcp.model.ForeignKeyInfo;
import com.schematomcp.model.SchemaModel;
import com.schematomcp.model.TableInfo;
import com.schematomcp.model.ToolDef;
import com.schematomcp.model.ToolPlan;
import com.schematomcp.plan.PlannerOptions;
import com.schematomcp.plan.Selection;
import com.schematomcp.plan.ShopFixture;
import com.schematomcp.plan.ToolPlanner;
import java.sql.Types;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import org.junit.jupiter.api.Test;

/**
 * Unit tests for {@link SchemaDiff}: one scenario per drift rule plus ordering and the
 * plan-only comparison used when no snapshot exists.
 */
class SchemaDiffTest {

    private static final PlannerOptions OPTIONS =
            new PlannerOptions("shop-mcp", "com.example.shopmcp");
    private static final SchemaModel SHOP = ShopFixture.model();

    @Test
    void tableRemovedUsedByEnabledToolIsBreaking() {
        DriftReport report = SchemaDiff.compare(SHOP, modelWithoutTable(SHOP, "customers"),
                plan(SHOP));

        DriftItem item = find(report.items(), "customers", null, "table removed");
        assertThat(item.kind()).isEqualTo(DriftKind.BREAKING);
        assertThat(item.affectedTools()).contains("get_customer_by_id");
    }

    @Test
    void tableRemovedUsedOnlyByDisabledToolIsMinor() {
        ToolPlan disabled = disableToolsReferencing(plan(SHOP), "customers");

        DriftReport report = SchemaDiff.compare(SHOP, modelWithoutTable(SHOP, "customers"),
                disabled);

        DriftItem item = find(report.items(), "customers", null, "table removed");
        assertThat(item.kind()).isEqualTo(DriftKind.MINOR);
        assertThat(item.affectedTools()).isEmpty();
    }

    @Test
    void newTableIsAdditive() {
        TableInfo reviews = new TableInfo("reviews", null,
                List.of(column("id", 1, "int8", Types.BIGINT, false, true, null, null, List.of()),
                        column("body", 2, "text", Types.VARCHAR, true, false, null, null,
                                List.of())),
                List.of("id"), List.of(), List.of(), -1L);

        DriftReport report = SchemaDiff.compare(SHOP, withTable(SHOP, reviews), plan(SHOP));

        DriftItem item = find(report.items(), "reviews", null, "new table");
        assertThat(item.kind()).isEqualTo(DriftKind.ADDITIVE);
    }

    @Test
    void columnRemovedUsedIsBreaking() {
        DriftReport report = SchemaDiff.compare(SHOP, removeColumn(SHOP, "customers", "email"),
                plan(SHOP));

        DriftItem item = find(report.items(), "customers", "email", "column removed");
        assertThat(item.kind()).isEqualTo(DriftKind.BREAKING);
        assertThat(item.affectedTools()).contains("get_customer_by_email");
    }

    @Test
    void columnRemovedUnusedIsMinor() {
        DriftReport report = SchemaDiff.compare(SHOP,
                removeColumn(SHOP, "customers", "password_hash"), plan(SHOP));

        DriftItem item = find(report.items(), "customers", "password_hash", "column removed");
        assertThat(item.kind()).isEqualTo(DriftKind.MINOR);
        assertThat(item.affectedTools()).isEmpty();
    }

    @Test
    void newColumnIsAdditiveAndMentionsItsType() {
        ColumnInfo apiToken = column("api_token", 7, "text", Types.VARCHAR, true, false, null,
                null, List.of());

        DriftReport report = SchemaDiff.compare(SHOP, addColumn(SHOP, "customers", apiToken),
                plan(SHOP));

        DriftItem item = find(report.items(), "customers", "api_token", "new column");
        assertThat(item.kind()).isEqualTo(DriftKind.ADDITIVE);
        assertThat(item.message()).contains("text");
    }

    @Test
    void typeChangeUsedIsBreaking() {
        SchemaModel after = replaceColumn(SHOP, "customers", "email",
                column("email", 3, "text", Types.VARCHAR, false, false, null, null, List.of()));

        DriftReport report = SchemaDiff.compare(SHOP, after, plan(SHOP));

        DriftItem item = find(report.items(), "customers", "email", "type changed");
        assertThat(item.kind()).isEqualTo(DriftKind.BREAKING);
        assertThat(item.message()).contains("varchar").contains("text");
        assertThat(item.affectedTools()).contains("get_customer_by_email");
    }

    @Test
    void enumValuesChangedIsBreakingWhenUsed() {
        SchemaModel after = replaceColumn(SHOP, "orders", "status",
                column("status", 4, "order_status", Types.VARCHAR, false, true, null, null,
                        List.of("pending", "paid")));

        DriftReport report = SchemaDiff.compare(SHOP, after, plan(SHOP));

        DriftItem item = find(report.items(), "orders", "status", "enum values changed");
        assertThat(item.kind()).isEqualTo(DriftKind.BREAKING);
        assertThat(item.affectedTools()).contains("list_orders_by_status");
    }

    @Test
    void nullableAndCommentChangesAreMinor() {
        SchemaModel after = replaceColumn(SHOP, "customers", "name",
                column("name", 2, "varchar", Types.VARCHAR, true, false, 120, "Full name",
                        List.of()));

        DriftReport report = SchemaDiff.compare(SHOP, after, plan(SHOP));

        DriftItem nullable = find(report.items(), "customers", "name", "nullable changed");
        DriftItem comment = find(report.items(), "customers", "name", "comment changed");
        assertThat(nullable.kind()).isEqualTo(DriftKind.MINOR);
        assertThat(comment.kind()).isEqualTo(DriftKind.MINOR);
    }

    @Test
    void primaryKeyChangeWithGetByPkToolIsBreaking() {
        TableInfo customers = table(SHOP, "customers");
        SchemaModel after = replaceTable(SHOP, new TableInfo(customers.name(),
                customers.comment(), customers.columns(), List.of("email"),
                customers.uniqueConstraints(), customers.indexes(), customers.estimatedRows()));

        DriftReport report = SchemaDiff.compare(SHOP, after, plan(SHOP));

        DriftItem item = find(report.items(), "customers", null, "primary key changed");
        assertThat(item.kind()).isEqualTo(DriftKind.BREAKING);
        assertThat(item.affectedTools()).contains("get_customer_by_id");
    }

    @Test
    void foreignKeyRemovedWithMatchingListByFkToolIsBreaking() {
        ForeignKeyInfo removed = SHOP.foreignKeys().stream()
                .filter(fk -> fk.name().equals("orders_customer_id_fkey"))
                .findFirst().orElseThrow();
        List<ForeignKeyInfo> remaining = new ArrayList<>(SHOP.foreignKeys());
        remaining.remove(removed);

        DriftReport report = SchemaDiff.compare(SHOP, withForeignKeys(SHOP, remaining),
                plan(SHOP));

        DriftItem item = find(report.items(), "orders", null, "foreign key removed");
        assertThat(item.kind()).isEqualTo(DriftKind.BREAKING);
        assertThat(item.affectedTools()).contains("list_orders_by_customer_id");
    }

    @Test
    void foreignKeyAddedIsAdditive() {
        ForeignKeyInfo added = SHOP.foreignKeys().stream()
                .filter(fk -> fk.name().equals("orders_customer_id_fkey"))
                .findFirst().orElseThrow();
        List<ForeignKeyInfo> without = new ArrayList<>(SHOP.foreignKeys());
        without.remove(added);
        SchemaModel before = withForeignKeys(SHOP, without);

        DriftReport report = SchemaDiff.compare(before, SHOP, plan(before));

        DriftItem item = find(report.items(), "orders", null, "foreign key added");
        assertThat(item.kind()).isEqualTo(DriftKind.ADDITIVE);
    }

    @Test
    void identicalModelsHaveNoDrift() {
        DriftReport report = SchemaDiff.compare(SHOP, SHOP, plan(SHOP));

        assertThat(report.hasDrift()).isFalse();
        assertThat(report.fromSnapshot()).isTrue();
        assertThat(report.format()).isEqualTo("No schema drift.");
    }

    @Test
    void itemsAreOrderedBreakingThenAdditiveThenMinor() {
        TableInfo customers = table(SHOP, "customers");
        List<ColumnInfo> columns = new ArrayList<>();
        for (ColumnInfo column : customers.columns()) {
            if (!column.name().equals("email") && !column.name().equals("password_hash")) {
                columns.add(column);
            }
        }
        columns.add(column("new_col", 20, "text", Types.VARCHAR, true, false, null, null,
                List.of()));
        SchemaModel after = replaceTable(SHOP, new TableInfo(customers.name(),
                customers.comment(), columns, customers.primaryKey(),
                customers.uniqueConstraints(), customers.indexes(), customers.estimatedRows()));

        DriftReport report = SchemaDiff.compare(SHOP, after, plan(SHOP));

        assertThat(report.items()).extracting(DriftItem::kind).containsExactly(
                DriftKind.BREAKING, DriftKind.ADDITIVE, DriftKind.MINOR);
    }

    @Test
    void compareToPlanMergesMissingTableToolsIntoOneItem() {
        ToolPlan plan = plan(SHOP);
        SchemaModel live = modelWithoutTable(SHOP, "customers");

        DriftReport report = SchemaDiff.compareToPlan(live, plan);

        List<DriftItem> items = report.items().stream()
                .filter(item -> "customers".equals(item.table()) && item.column() == null)
                .toList();
        assertThat(items).hasSize(1);
        assertThat(items.get(0).kind()).isEqualTo(DriftKind.BREAKING);
        assertThat(items.get(0).affectedTools())
                .contains("get_customer_by_id", "list_orders_by_customer_id");
        assertThat(report.fromSnapshot()).isFalse();
    }

    @Test
    void compareToPlanMergesMissingColumnToolsIntoOneItem() {
        ToolPlan plan = plan(SHOP);
        SchemaModel live = removeColumn(SHOP, "customers", "id");

        DriftReport report = SchemaDiff.compareToPlan(live, plan);

        List<DriftItem> items = report.items().stream()
                .filter(item -> "customers".equals(item.table())
                        && "id".equals(item.column())
                        && item.message().equals("column removed"))
                .toList();
        assertThat(items).hasSize(1);
        assertThat(items.get(0).kind()).isEqualTo(DriftKind.BREAKING);
        assertThat(items.get(0).affectedTools())
                .contains("get_customer_by_id")
                .hasSizeGreaterThan(1);
    }

    @Test
    void compareToPlanReportsUnknownLiveTableAsAdditive() {
        ToolPlan plan = plan(SHOP);
        TableInfo audit = new TableInfo("audit_log", null,
                List.of(column("id", 1, "int8", Types.BIGINT, false, true, null, null,
                        List.of())),
                List.of("id"), List.of(), List.of(), -1L);

        DriftReport report = SchemaDiff.compareToPlan(withTable(SHOP, audit), plan);

        assertThat(report.items()).hasSize(1);
        assertThat(report.items().get(0).kind()).isEqualTo(DriftKind.ADDITIVE);
        assertThat(report.items().get(0).table()).isEqualTo("audit_log");
    }

    @Test
    void planOnlyReportMentionsMissingSnapshot() {
        DriftReport clean = SchemaDiff.compareToPlan(SHOP, plan(SHOP));

        assertThat(clean.fromSnapshot()).isFalse();
        assertThat(clean.format()).contains("No schema drift.")
                .contains("no schema.json snapshot");

        DriftReport drifted = SchemaDiff.compareToPlan(modelWithoutTable(SHOP, "customers"),
                plan(SHOP));
        assertThat(drifted.format()).contains("no schema.json snapshot");
    }

    private static ToolPlan plan(SchemaModel model) {
        return ToolPlanner.plan(model, Selection.defaults(model), OPTIONS);
    }

    private static ToolPlan disableToolsReferencing(ToolPlan plan, String table) {
        List<ToolDef> tools = new ArrayList<>();
        for (ToolDef tool : plan.tools()) {
            boolean references = table.equals(tool.table()) || table.equals(tool.relatedTable());
            tools.add(references
                    ? new ToolDef(tool.name(), tool.title(), tool.description(), tool.kind(),
                            tool.table(), tool.relatedTable(), tool.params(), tool.outputColumns(),
                            tool.sql(), tool.returnsSingleRow(), false)
                    : tool);
        }
        return new ToolPlan(plan.serverName(), plan.javaPackage(), tools, plan.warnings());
    }

    private static DriftItem find(List<DriftItem> items, String table, String column,
                                  String messagePart) {
        return items.stream()
                .filter(item -> Objects.equals(item.table(), table)
                        && Objects.equals(item.column(), column)
                        && item.message().contains(messagePart))
                .findFirst()
                .orElseThrow(() -> new AssertionError("missing drift item for " + table + "."
                        + column + " containing '" + messagePart + "': " + items));
    }

    private static ColumnInfo column(String name, int ordinal, String pgType, int jdbcType,
                                     boolean nullable, boolean hasDefault, Integer maxLength,
                                     String comment, List<String> enumValues) {
        return new ColumnInfo(name, ordinal, pgType, jdbcType, nullable, hasDefault, maxLength,
                comment, enumValues);
    }

    private static TableInfo table(SchemaModel model, String name) {
        return model.tables().stream()
                .filter(table -> table.name().equals(name))
                .findFirst()
                .orElseThrow(() -> new AssertionError("missing table " + name));
    }

    private static SchemaModel modelWithoutTable(SchemaModel model, String name) {
        List<TableInfo> tables = new ArrayList<>(model.tables());
        tables.removeIf(table -> table.name().equals(name));
        return new SchemaModel(model.databaseProductVersion(), model.schemaName(), tables,
                model.foreignKeys());
    }

    private static SchemaModel withTable(SchemaModel model, TableInfo added) {
        List<TableInfo> tables = new ArrayList<>(model.tables());
        tables.add(added);
        return new SchemaModel(model.databaseProductVersion(), model.schemaName(), tables,
                model.foreignKeys());
    }

    private static SchemaModel replaceTable(SchemaModel model, TableInfo replacement) {
        List<TableInfo> tables = new ArrayList<>();
        for (TableInfo table : model.tables()) {
            tables.add(table.name().equals(replacement.name()) ? replacement : table);
        }
        return new SchemaModel(model.databaseProductVersion(), model.schemaName(), tables,
                model.foreignKeys());
    }

    private static SchemaModel removeColumn(SchemaModel model, String tableName, String column) {
        TableInfo table = table(model, tableName);
        List<ColumnInfo> columns = new ArrayList<>(table.columns());
        columns.removeIf(candidate -> candidate.name().equals(column));
        return replaceTable(model, new TableInfo(table.name(), table.comment(), columns,
                table.primaryKey(), table.uniqueConstraints(), table.indexes(),
                table.estimatedRows()));
    }

    private static SchemaModel addColumn(SchemaModel model, String tableName, ColumnInfo added) {
        TableInfo table = table(model, tableName);
        List<ColumnInfo> columns = new ArrayList<>(table.columns());
        columns.add(added);
        return replaceTable(model, new TableInfo(table.name(), table.comment(), columns,
                table.primaryKey(), table.uniqueConstraints(), table.indexes(),
                table.estimatedRows()));
    }

    private static SchemaModel replaceColumn(SchemaModel model, String tableName, String columnName,
                                             ColumnInfo replacement) {
        TableInfo table = table(model, tableName);
        List<ColumnInfo> columns = new ArrayList<>();
        for (ColumnInfo column : table.columns()) {
            columns.add(column.name().equals(columnName) ? replacement : column);
        }
        return replaceTable(model, new TableInfo(table.name(), table.comment(), columns,
                table.primaryKey(), table.uniqueConstraints(), table.indexes(),
                table.estimatedRows()));
    }

    private static SchemaModel withForeignKeys(SchemaModel model, List<ForeignKeyInfo> foreignKeys) {
        return new SchemaModel(model.databaseProductVersion(), model.schemaName(), model.tables(),
                foreignKeys);
    }
}
