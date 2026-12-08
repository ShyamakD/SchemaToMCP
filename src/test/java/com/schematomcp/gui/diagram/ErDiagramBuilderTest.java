package com.schematomcp.gui.diagram;

import static org.assertj.core.api.Assertions.assertThat;

import com.schematomcp.model.ColumnInfo;
import com.schematomcp.model.SchemaModel;
import com.schematomcp.model.TableInfo;
import com.schematomcp.plan.Selection;
import com.schematomcp.plan.ShopFixture;
import com.schematomcp.plan.TableSelection;
import java.sql.Types;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class ErDiagramBuilderTest {

    private static List<String> lines(String output) {
        return output.lines().toList();
    }

    private static List<String> relationshipLines(String output) {
        return lines(output).stream().filter(line -> line.contains("||--o{")).toList();
    }

    private static Selection defaultsSelection() {
        return Selection.defaults(ShopFixture.model());
    }

    private static Selection selectionWith(Map<String, TableSelection> overrides) {
        Map<String, TableSelection> tables = new LinkedHashMap<>(defaultsSelection().tables());
        tables.putAll(overrides);
        return new Selection("public", tables);
    }

    private static Selection allUnexposed() {
        Map<String, TableSelection> tables = new LinkedHashMap<>();
        for (TableInfo table : ShopFixture.model().tables()) {
            tables.put(table.name(), new TableSelection(false, Set.of(), Set.of()));
        }
        return new Selection("public", tables);
    }

    private static SchemaModel singleTableModel(String tableName, String columnName) {
        TableInfo table = new TableInfo(tableName, null,
                List.of(new ColumnInfo(columnName, 1, "varchar", Types.VARCHAR, true, false,
                        null, null, List.of())),
                List.of(), List.of(), List.of(), -1);
        return new SchemaModel("16.2", "public", List.of(table), List.of());
    }

    @Test
    void outputStartsWithErDiagramAndHasNoTrailingNewline() {
        String output = ErDiagramBuilder.build(ShopFixture.model(), defaultsSelection());

        assertThat(output).startsWith("erDiagram\n");
        assertThat(output).doesNotEndWith("\n");
    }

    @Test
    void entityBlocksAppearInModelOrder() {
        String output = ErDiagramBuilder.build(ShopFixture.model(), defaultsSelection());

        List<String> headers = lines(output).stream()
                .filter(line -> line.startsWith("    ") && line.endsWith(" {"))
                .toList();
        assertThat(headers).containsExactly(
                "    customers {",
                "    order_items {",
                "    orders {",
                "    products {");
    }

    @Test
    void customersBlockOmitsHiddenPasswordHashAndShowsKeys() {
        String output = ErDiagramBuilder.build(ShopFixture.model(), defaultsSelection());

        assertThat(lines(output)).containsSubsequence(
                "    customers {",
                "        int8 id PK",
                "        varchar name",
                "        varchar email UK",
                "        varchar country",
                "        timestamptz created_at",
                "    }");
        assertThat(output).doesNotContain("password_hash");
    }

    @Test
    void keySuffixesFollowPkFkUkOrder() {
        String output = ErDiagramBuilder.build(ShopFixture.model(), defaultsSelection());

        assertThat(lines(output)).contains(
                "        int8 order_id PK, FK",
                "        int8 product_id PK, FK",
                "        int8 customer_id FK",
                "        varchar sku UK");
    }

    @Test
    void relationshipsAreSortedByForeignKeyName() {
        String output = ErDiagramBuilder.build(ShopFixture.model(), defaultsSelection());

        assertThat(relationshipLines(output)).containsExactly(
                "    orders ||--o{ order_items : order_id",
                "    products ||--o{ order_items : product_id",
                "    customers ||--o{ orders : customer_id");
    }

    @Test
    void unexposingTableRemovesBlockAndEveryRelationshipTouchingIt() {
        Selection selection = selectionWith(
                Map.of("orders", new TableSelection(false, Set.of(), Set.of())));

        String output = ErDiagramBuilder.build(ShopFixture.model(), selection);

        assertThat(lines(output)).doesNotContain("    orders {");
        assertThat(lines(output)).contains("    order_items {", "    customers {", "    products {");
        assertThat(relationshipLines(output)).containsExactly(
                "    products ||--o{ order_items : product_id");
    }

    @Test
    void hidingColumnRemovesOnlyThatLine() {
        String defaults = ErDiagramBuilder.build(ShopFixture.model(), defaultsSelection());
        Selection selection = selectionWith(
                Map.of("customers", new TableSelection(true, Set.of("email", "password_hash"), Set.of())));

        String output = ErDiagramBuilder.build(ShopFixture.model(), selection);

        List<String> expected = new ArrayList<>(lines(defaults));
        expected.remove("        varchar email UK");
        assertThat(lines(output)).isEqualTo(expected);
        assertThat(relationshipLines(output)).isEqualTo(relationshipLines(defaults));
    }

    @Test
    void entityWithNoVisibleColumnsIsABareLine() {
        Selection selection = selectionWith(Map.of("products", new TableSelection(true,
                Set.of("id", "sku", "name", "price", "active", "attributes"), Set.of())));

        String output = ErDiagramBuilder.build(ShopFixture.model(), selection);

        assertThat(lines(output)).contains("    products").doesNotContain("    products {");
        assertThat(relationshipLines(output))
                .contains("    products ||--o{ order_items : product_id");
    }

    @Test
    void tableAndColumnNamesAreSanitized() {
        SchemaModel model = singleTableModel("order", "user-name");

        String output = ErDiagramBuilder.build(model, Selection.defaults(model));

        assertThat(output).isEqualTo(String.join("\n",
                "erDiagram",
                "    order {",
                "        varchar user_name",
                "    }"));
    }

    @Test
    void sanitizeReplacesUnsupportedCharacters() {
        assertThat(ErDiagramBuilder.sanitize("order")).isEqualTo("order");
        assertThat(ErDiagramBuilder.sanitize("order_items")).isEqualTo("order_items");
        assertThat(ErDiagramBuilder.sanitize("user-name")).isEqualTo("user_name");
        assertThat(ErDiagramBuilder.sanitize("user name")).isEqualTo("user_name");
        assertThat(ErDiagramBuilder.sanitize("héllo")).isEqualTo("h_llo");
    }

    @Test
    void sanitizePrefixesEmptyAndLeadingDigitNames() {
        assertThat(ErDiagramBuilder.sanitize("")).isEqualTo("t_");
        assertThat(ErDiagramBuilder.sanitize("2fa_codes")).isEqualTo("t_2fa_codes");
        assertThat(ErDiagramBuilder.sanitize("9")).isEqualTo("t_9");
    }

    @Test
    void buildIsDeterministic() {
        String first = ErDiagramBuilder.build(ShopFixture.model(), defaultsSelection());
        String second = ErDiagramBuilder.build(ShopFixture.model(), defaultsSelection());

        assertThat(first).isEqualTo(second);
    }

    @Test
    void emptySelectionGivesJustErDiagram() {
        String output = ErDiagramBuilder.build(ShopFixture.model(), allUnexposed());

        assertThat(output).isEqualTo("erDiagram");
    }
}
