package com.schematomcp.plan;

import static org.assertj.core.api.Assertions.assertThat;

import com.schematomcp.model.ColumnInfo;
import com.schematomcp.model.SchemaModel;
import com.schematomcp.model.TableInfo;
import java.sql.Types;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class SelectionTest {

    private static ColumnInfo column(String name, String pgType) {
        return new ColumnInfo(name, 1, pgType, Types.VARCHAR, true, false, null, null, List.of());
    }

    private static SchemaModel model() {
        TableInfo customers = new TableInfo("customers", null,
                List.of(column("id", "int8"), column("name", "varchar"), column("password_hash", "text"),
                        column("api_key", "varchar"), column("email", "varchar"), column("created_at", "timestamptz"),
                        column("salt", "text")),
                List.of("id"), List.of(), List.of(), -1L);
        TableInfo orders = new TableInfo("orders", null,
                List.of(column("id", "int8"), column("customer_id", "int8"), column("status", "order_status")),
                List.of("id"), List.of(), List.of(), -1L);
        return new SchemaModel("PostgreSQL 16", "public", List.of(customers, orders), List.of());
    }

    @Test
    void defaultsExposeEveryTable() {
        Selection selection = Selection.defaults(model());

        assertThat(selection.schemaName()).isEqualTo("public");
        assertThat(selection.tables()).containsOnlyKeys("customers", "orders");
        assertThat(selection.isExposed("customers")).isTrue();
        assertThat(selection.isExposed("orders")).isTrue();
    }

    @Test
    void defaultsHideSensitiveColumns() {
        Selection selection = Selection.defaults(model());

        assertThat(selection.hidden("customers")).containsExactlyInAnyOrder("password_hash", "api_key", "salt");
        assertThat(selection.hidden("orders")).isEmpty();
        assertThat(selection.hidden("customers")).doesNotContain("id", "name", "email", "created_at");
    }

    @Test
    void forTableDefaultsToExposedWhenAbsent() {
        Selection selection = Selection.defaults(model());

        TableSelection unknown = selection.forTable("missing_table");

        assertThat(unknown.exposed()).isTrue();
        assertThat(unknown.hiddenColumns()).isEmpty();
        assertThat(unknown.extraFilterColumns()).isEmpty();
        assertThat(selection.isExposed("missing_table")).isTrue();
        assertThat(selection.hidden("missing_table")).isEmpty();
    }

    @Test
    void forTableReturnsConfiguredSelection() {
        TableSelection configured = new TableSelection(false, Set.of("name"), Set.of("country"));
        Selection selection = new Selection("public", Map.of("customers", configured));

        assertThat(selection.forTable("customers")).isEqualTo(configured);
        assertThat(selection.isExposed("customers")).isFalse();
        assertThat(selection.hidden("customers")).containsExactly("name");
    }

    @Test
    void tableSelectionTreatsNullSetsAsEmpty() {
        TableSelection selection = new TableSelection(true, null, null);

        assertThat(selection.hiddenColumns()).isEmpty();
        assertThat(selection.extraFilterColumns()).isEmpty();
    }
}
