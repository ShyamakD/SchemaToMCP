package com.schematomcp.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import com.schematomcp.model.SchemaModel;
import com.schematomcp.plan.Selection;
import com.schematomcp.plan.ShopFixture;
import java.util.Set;
import org.junit.jupiter.api.Test;

class CliSelectionsTest {

    private final SchemaModel model = ShopFixture.model();

    @Test
    void tablesFilterExposesOnlySelectedTables() {
        Selection selection = CliSelections.apply(model, Set.of("customers"), Set.of(), Set.of());

        assertThat(selection.isExposed("customers")).isTrue();
        assertThat(selection.isExposed("orders")).isFalse();
        assertThat(selection.isExposed("order_items")).isFalse();
        assertThat(selection.isExposed("products")).isFalse();
    }

    @Test
    void hideAddsTableColumnToHiddenColumns() {
        Selection selection = CliSelections.apply(model, Set.of(), Set.of("orders.amount"),
                Set.of());

        assertThat(selection.hidden("orders")).contains("amount");
        assertThat(selection.hidden("customers")).contains("password_hash");
    }

    @Test
    void filterAddsExtraFilterColumns() {
        Selection selection = CliSelections.apply(model, Set.of(), Set.of(),
                Set.of("orders.status"));

        assertThat(selection.forTable("orders").extraFilterColumns()).contains("status");
        assertThat(selection.forTable("customers").extraFilterColumns()).isEmpty();
    }

    @Test
    void unknownTableOrColumnIsIgnored() {
        assertThatCode(() -> CliSelections.apply(model, Set.of(),
                Set.of("ghost.amount", "orders.no_such_column"),
                Set.of("ghost.status")))
                .doesNotThrowAnyException();

        Selection selection = CliSelections.apply(model, Set.of(),
                Set.of("ghost.amount", "orders.no_such_column"), Set.of("ghost.status"));
        assertThat(selection.hidden("orders")).doesNotContain("no_such_column");
        assertThat(selection.forTable("orders").extraFilterColumns()).isEmpty();
    }
}
