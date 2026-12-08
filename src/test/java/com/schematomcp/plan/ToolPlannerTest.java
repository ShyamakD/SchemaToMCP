package com.schematomcp.plan;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.schematomcp.model.ColumnInfo;
import com.schematomcp.model.ForeignKeyInfo;
import com.schematomcp.model.IndexInfo;
import com.schematomcp.model.ParamDef;
import com.schematomcp.model.SchemaModel;
import com.schematomcp.model.TableInfo;
import com.schematomcp.model.ToolDef;
import com.schematomcp.model.ToolPlan;
import com.schematomcp.model.UniqueConstraintInfo;
import java.sql.Types;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Behavioural tests for {@link ToolPlanner} against the shop fixture and a few focused models.
 */
class ToolPlannerTest {

    private static final PlannerOptions OPTIONS =
            new PlannerOptions("shop-mcp", "com.example.shopmcp");
    private static final SchemaModel MODEL = ShopFixture.model();
    private static final Selection DEFAULT_SELECTION = Selection.defaults(MODEL);

    @Test
    void producesTheSixteenSpecToolsInOrder() {
        List<String> names = plan().tools().stream().map(ToolDef::name).toList();
        assertThat(names).containsExactly(
                "get_customer_by_id",
                "get_customer_by_email",
                "list_customers",
                "list_customers_by_country",
                "get_order_item_by_order_id_and_product_id",
                "list_order_items",
                "list_order_items_by_order_id",
                "list_order_items_by_product_id",
                "get_order_by_id",
                "list_orders",
                "list_orders_by_customer_id",
                "list_orders_by_status",
                "get_product_by_id",
                "get_product_by_sku",
                "list_products",
                "list_products_by_active");
    }

    @Test
    void listOrdersByCustomerSqlMatchesSpecWorkedExample() {
        SchemaModel model = workedExample();
        ToolPlan plan = ToolPlanner.plan(model, Selection.defaults(model), OPTIONS);

        assertThat(find(plan, "list_orders_by_customer_id").sql()).isEqualTo("""
                SELECT "id", "customer_id", "amount", "status"
                FROM "public"."orders"
                WHERE "customer_id" = ?
                ORDER BY "id"
                LIMIT ? OFFSET ?""");
    }

    @Test
    void neverExposesPasswordHash() {
        ToolPlan plan = plan();
        for (ToolDef tool : plan.tools()) {
            assertThat(tool.sql()).doesNotContain("password_hash");
            assertThat(tool.outputColumns()).doesNotContain("password_hash");
            for (ParamDef param : tool.params()) {
                assertThat(param.name()).isNotEqualTo("password_hash");
                assertThat(param.column()).isNotEqualTo("password_hash");
            }
        }
    }

    @Test
    void isDeterministicIncludingJacksonSerialization() throws Exception {
        ToolPlan first = plan();
        ToolPlan second = plan();
        assertThat(first).isEqualTo(second);

        ObjectMapper mapper = new ObjectMapper();
        assertThat(mapper.writeValueAsString(first))
                .isEqualTo(mapper.writeValueAsString(second));
    }

    @Test
    void quotesReservedWordTableAndColumn() {
        TableInfo order = new TableInfo("order", null,
                List.of(
                        column("id", 1, "int8", Types.BIGINT, false, true, null),
                        column("user", 2, "varchar", Types.VARCHAR, false, false, 50)),
                List.of("id"),
                List.of(),
                List.of(new IndexInfo("order_pkey", List.of("id"), true)),
                -1);
        SchemaModel model = new SchemaModel("16", "public", List.of(order), List.of());

        ToolPlan plan = ToolPlanner.plan(model, Selection.defaults(model), OPTIONS);

        ToolDef getById = find(plan, "get_order_by_id");
        assertThat(getById.sql()).contains("\"order\"").contains("\"user\"");
        assertThat(plan.tools()).allSatisfy(tool ->
                assertThat(tool.name()).matches("^[a-z][a-z0-9_]{0,63}$"));
    }

    @Test
    void tableWithoutPrimaryKeyGetsListAndWarning() {
        TableInfo widgets = new TableInfo("widgets", null,
                List.of(column("name", 1, "varchar", Types.VARCHAR, false, false, 50)),
                List.of(),
                List.of(),
                List.of(),
                -1);
        SchemaModel model = new SchemaModel("16", "public", List.of(widgets), List.of());

        ToolPlan plan = ToolPlanner.plan(model, Selection.defaults(model), OPTIONS);

        assertThat(plan.tools()).extracting(ToolDef::name).contains("list_widgets");
        assertThat(plan.warnings()).isNotEmpty();
        assertThat(plan.warnings()).anySatisfy(warning ->
                assertThat(warning.toLowerCase()).contains("primary key"));
    }

    @Test
    void hidingPrimaryKeyRemovesGetByPk() {
        Selection selection = new Selection("public",
                Map.of("customers", new TableSelection(true, Set.of("id"), Set.of())));

        ToolPlan plan = ToolPlanner.plan(MODEL, selection, OPTIONS);

        assertThat(plan.tools()).extracting(ToolDef::name)
                .doesNotContain("get_customer_by_id")
                .contains("list_customers");
    }

    @Test
    void unexposedParentRemovesListByFk() {
        Selection selection = new Selection("public",
                Map.of("customers", new TableSelection(false, Set.of(), Set.of())));

        ToolPlan plan = ToolPlanner.plan(MODEL, selection, OPTIONS);

        assertThat(plan.tools()).extracting(ToolDef::name)
                .doesNotContain("list_orders_by_customer_id");
    }

    @Test
    void namesAreUniqueAndValid() {
        List<String> names = plan().tools().stream().map(ToolDef::name).toList();
        assertThat(names).doesNotHaveDuplicates();
        assertThat(names).allSatisfy(name ->
                assertThat(name).matches("^[a-z][a-z0-9_]{0,63}$"));
    }

    private static ToolPlan plan() {
        return ToolPlanner.plan(MODEL, DEFAULT_SELECTION, OPTIONS);
    }

    private static ToolDef find(ToolPlan plan, String name) {
        return plan.tools().stream()
                .filter(tool -> tool.name().equals(name))
                .findFirst()
                .orElseThrow(() -> new AssertionError("missing tool: " + name));
    }

    private static SchemaModel workedExample() {
        TableInfo customers = new TableInfo("customers", null,
                List.of(
                        column("id", 1, "int8", Types.BIGINT, false, true, null),
                        column("name", 2, "varchar", Types.VARCHAR, false, false, 120),
                        column("email", 3, "varchar", Types.VARCHAR, false, false, 200),
                        column("country", 4, "varchar", Types.VARCHAR, false, false, 2)),
                List.of("id"),
                List.of(new UniqueConstraintInfo("customers_email_key", List.of("email"))),
                List.of(
                        new IndexInfo("customers_email_key", List.of("email"), true),
                        new IndexInfo("customers_pkey", List.of("id"), true),
                        new IndexInfo("idx_customers_country", List.of("country"), false)),
                -1);
        TableInfo orders = new TableInfo("orders", null,
                List.of(
                        column("id", 1, "int8", Types.BIGINT, false, true, null),
                        column("customer_id", 2, "int8", Types.BIGINT, false, false, null),
                        column("amount", 3, "numeric", Types.NUMERIC, false, false, null),
                        enumColumn("status", 4, "order_status", false,
                                List.of("pending", "paid", "shipped", "cancelled"))),
                List.of("id"),
                List.of(),
                List.of(
                        new IndexInfo("idx_orders_customer", List.of("customer_id"), false),
                        new IndexInfo("orders_pkey", List.of("id"), true)),
                -1);
        return new SchemaModel("16", "public", List.of(customers, orders),
                List.of(new ForeignKeyInfo("orders_customer_id_fkey", "orders",
                        List.of("customer_id"), "customers", List.of("id"))));
    }

    private static ColumnInfo column(String name, int ordinal, String pgType, int jdbcType,
                                     boolean nullable, boolean hasDefault, Integer maxLength) {
        return new ColumnInfo(name, ordinal, pgType, jdbcType, nullable, hasDefault, maxLength,
                null, List.of());
    }

    private static ColumnInfo enumColumn(String name, int ordinal, String pgType, boolean nullable,
                                         List<String> enumValues) {
        return new ColumnInfo(name, ordinal, pgType, Types.VARCHAR, nullable, false, null, null,
                enumValues);
    }
}
