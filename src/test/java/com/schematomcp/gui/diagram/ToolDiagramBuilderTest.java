package com.schematomcp.gui.diagram;

import static org.assertj.core.api.Assertions.assertThat;

import com.schematomcp.model.SchemaModel;
import com.schematomcp.model.ToolDef;
import com.schematomcp.model.ToolKind;
import com.schematomcp.model.ToolPlan;
import com.schematomcp.plan.PlannerOptions;
import com.schematomcp.plan.Selection;
import com.schematomcp.plan.ShopFixture;
import com.schematomcp.plan.ToolEdits;
import com.schematomcp.plan.ToolPlanner;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

class ToolDiagramBuilderTest {

    private static final PlannerOptions OPTIONS = new PlannerOptions("shop-mcp", "com.example.shopmcp");

    private static ToolPlan shopPlan() {
        SchemaModel model = ShopFixture.model();
        return ToolPlanner.plan(model, Selection.defaults(model), OPTIONS);
    }

    @Test
    void startsWithFlowchartAndServerNode() {
        List<String> lines = lines(ToolDiagramBuilder.build(shopPlan()));

        assertThat(lines.get(0)).isEqualTo("flowchart LR");
        assertThat(lines.get(1)).isEqualTo("    server[\"shop-mcp\"]");
    }

    @Test
    void groupsEnabledToolsUnderAlphabeticalTableSubgraphs() {
        ToolPlan plan = shopPlan();
        String diagram = ToolDiagramBuilder.build(plan);
        List<String> lines = lines(diagram);

        int customers = lines.indexOf("    subgraph sg_customers[\"customers\"]");
        int orderItems = lines.indexOf("    subgraph sg_order_items[\"order_items\"]");
        int orders = lines.indexOf("    subgraph sg_orders[\"orders\"]");
        int products = lines.indexOf("    subgraph sg_products[\"products\"]");
        assertThat(customers).isGreaterThanOrEqualTo(0);
        assertThat(orderItems).isGreaterThan(customers);
        assertThat(orders).isGreaterThan(orderItems);
        assertThat(products).isGreaterThan(orders);

        assertThat(plan.tools()).hasSize(16);
        for (ToolDef tool : plan.tools()) {
            String node = "        " + ErDiagramBuilder.sanitize(tool.name())
                    + "[\"" + tool.name() + "\"]";
            assertThat(count(diagram, node)).as("node for " + tool.name()).isEqualTo(1);
            assertThat(subgraphBlock(lines, tool.table())).as("subgraph of " + tool.table())
                    .contains(node);
        }
    }

    @Test
    void emitsCylinderTableNodesAndServerEdgesForEveryTool() {
        ToolPlan plan = shopPlan();
        String diagram = ToolDiagramBuilder.build(plan);

        for (String table : List.of("customers", "order_items", "orders", "products")) {
            assertThat(diagram).contains("    tbl_" + table + "[(\"" + table + "\")]");
        }
        for (ToolDef tool : plan.tools()) {
            assertThat(diagram).contains("    server --> " + ErDiagramBuilder.sanitize(tool.name()));
        }
        assertThat(diagram.lines().filter(line -> line.startsWith("    server --> ")).count())
                .isEqualTo(16);
    }

    @Test
    void drawsSolidAndDottedEdgesForForeignKeyTools() {
        String diagram = ToolDiagramBuilder.build(shopPlan());

        assertThat(diagram).contains("    list_orders_by_customer_id --> tbl_orders");
        assertThat(diagram).contains("    list_orders_by_customer_id -.-> tbl_customers");
        assertThat(diagram).doesNotContain("    list_customers -.->");
    }

    @Test
    void disabledTableLosesItsSubgraphButKeepsRelatedTableNode() {
        ToolPlan plan = shopPlan();
        List<ToolDef> edited = new ArrayList<>();
        for (ToolDef tool : plan.tools()) {
            edited.add(tool.table().equals("products") ? ToolEdits.enable(tool, false) : tool);
        }
        String diagram = ToolDiagramBuilder.build(ToolEdits.replaceAll(plan, edited));

        assertThat(diagram).doesNotContain("sg_products");
        assertThat(diagram).doesNotContain("        get_product_by_id[\"");
        assertThat(diagram).contains("sg_orders");
        assertThat(diagram).contains("tbl_products");
        assertThat(diagram).contains("    list_order_items_by_product_id -.-> tbl_products");
    }

    @Test
    void noEnabledToolsGivesOnlyHeaderLines() {
        ToolPlan plan = shopPlan();
        List<ToolDef> disabled = new ArrayList<>();
        for (ToolDef tool : plan.tools()) {
            disabled.add(ToolEdits.enable(tool, false));
        }
        String diagram = ToolDiagramBuilder.build(ToolEdits.replaceAll(plan, disabled));

        assertThat(diagram).isEqualTo("flowchart LR\n    server[\"shop-mcp\"]");
        assertThat(lines(diagram)).hasSize(2);
    }

    @Test
    void blankServerNameUsesPlaceholder() {
        ToolPlan plan = new ToolPlan("", "com.example", List.of(), List.of());

        String diagram = ToolDiagramBuilder.build(plan);

        assertThat(diagram).contains("    server[\"MCP server\"]");
        assertThat(diagram).doesNotContain("[\"\"]");
    }

    @Test
    void nullServerNameUsesPlaceholder() {
        ToolPlan plan = new ToolPlan(null, "com.example", List.of(), List.of());

        String diagram = ToolDiagramBuilder.build(plan);

        assertThat(diagram).contains("    server[\"MCP server\"]");
        assertThat(diagram).doesNotContain("[\"\"]");
    }

    @Test
    void blankTableAndToolNamesUsePlaceholders() {
        ToolDef tool = new ToolDef("", "Blank", "Blank tool", ToolKind.LIST, "  ",
                null, List.of(), List.of(), "SELECT 1", false, true);
        ToolPlan plan = new ToolPlan("", "com.example", List.of(tool), List.of());

        String diagram = ToolDiagramBuilder.build(plan);

        assertThat(diagram).contains("[\"table\"]");
        assertThat(diagram).contains("[(\"table\")]");
        assertThat(diagram).contains("[\"tool\"]");
        assertThat(diagram).doesNotContain("[\"\"]");
        assertThat(diagram).doesNotContain("[(\"\")]");
    }

    @Test
    void sanitizesOddNames() {
        ToolDef tool = new ToolDef("odd-name!", "Odd", "Odd tool", ToolKind.LIST, "order items",
                null, List.of(), List.of(), "SELECT 1", false, true);
        ToolPlan plan = new ToolPlan("my \"shop\"", "com.example", List.of(tool), List.of());

        String diagram = ToolDiagramBuilder.build(plan);

        assertThat(diagram).contains("    server[\"my shop\"]");
        assertThat(diagram).contains("    subgraph sg_order_items[\"order items\"]");
        assertThat(diagram).contains("        odd_name_[\"odd-name!\"]");
        assertThat(diagram).contains("    tbl_order_items[(\"order items\")]");
        assertThat(diagram).contains("    server --> odd_name_");
        assertThat(diagram).contains("    odd_name_ --> tbl_order_items");
    }

    @Test
    void outputHasNoTrailingNewlineAndIsDeterministic() {
        String first = ToolDiagramBuilder.build(shopPlan());

        assertThat(first).doesNotEndWith("\n");
        assertThat(ToolDiagramBuilder.build(shopPlan())).isEqualTo(first);
    }

    private static List<String> lines(String diagram) {
        return Arrays.asList(diagram.split("\n", -1));
    }

    private static long count(String diagram, String node) {
        return diagram.lines().filter(line -> line.equals(node)).count();
    }

    private static List<String> subgraphBlock(List<String> lines, String table) {
        String start = "    subgraph sg_" + ErDiagramBuilder.sanitize(table)
                + "[\"" + table + "\"]";
        int from = lines.indexOf(start);
        if (from < 0) {
            return List.of();
        }
        int to = from + 1;
        while (to < lines.size() && !lines.get(to).equals("    end")) {
            to++;
        }
        return lines.subList(from + 1, to);
    }
}
