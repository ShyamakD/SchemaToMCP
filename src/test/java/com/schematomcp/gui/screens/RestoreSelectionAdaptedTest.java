package com.schematomcp.gui.screens;

import static org.assertj.core.api.Assertions.assertThat;

import com.schematomcp.model.ColumnInfo;
import com.schematomcp.model.SchemaModel;
import com.schematomcp.model.TableInfo;
import com.schematomcp.plan.Selection;
import com.schematomcp.plan.TableSelection;
import java.sql.Types;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * Unit tests for {@link RestoreSelection#adapted(Selection, SchemaModel, SchemaModel)}.
 *
 * <p>The models are built by hand so no database or JavaFX toolkit is needed.</p>
 */
class RestoreSelectionAdaptedTest {

    @Test
    void keepsExistingChoicesIncludingAnUnhiddenColumn() {
        SchemaModel oldModel = model(table("customers", "id", "password_hash", "email"));
        SchemaModel newModel = model(table("customers", "id", "password_hash", "email",
                "created_at"));
        Selection current = selection(Map.of("customers",
                new TableSelection(true, Set.of(), Set.of("email"))));

        Selection adapted = RestoreSelection.adapted(current, oldModel, newModel);

        assertThat(adapted).isNotNull();
        assertThat(adapted.tables()).containsOnlyKeys("customers");
        TableSelection customers = adapted.forTable("customers");
        assertThat(customers.exposed()).isTrue();
        // password_hash was un-hidden by the user and is not newly added, so it stays visible.
        assertThat(customers.hiddenColumns()).doesNotContain("password_hash");
        assertThat(customers.extraFilterColumns()).containsExactly("email");
    }

    @Test
    void keepsAnExposedFalseChoice() {
        SchemaModel schema = model(table("customers", "id", "name"));
        Selection current = selection(Map.of("customers",
                new TableSelection(false, Set.of("name"), Set.of())));

        Selection adapted = RestoreSelection.adapted(current, schema, schema);

        assertThat(adapted.forTable("customers").exposed()).isFalse();
        assertThat(adapted.forTable("customers").hiddenColumns()).containsExactly("name");
    }

    @Test
    void dropsRemovedTablesAndColumns() {
        SchemaModel oldModel = model(table("orders", "id", "amount", "status"),
                table("legacy", "id"));
        SchemaModel newModel = model(table("orders", "id"));
        Selection current = selection(Map.of(
                "orders", new TableSelection(true, Set.of("amount"), Set.of("status")),
                "legacy", new TableSelection(true, Set.of(), Set.of())));

        Selection adapted = RestoreSelection.adapted(current, oldModel, newModel);

        assertThat(adapted.tables()).containsOnlyKeys("orders");
        TableSelection orders = adapted.forTable("orders");
        assertThat(orders.hiddenColumns()).isEmpty();
        assertThat(orders.extraFilterColumns()).isEmpty();
    }

    @Test
    void exposesNewTablesWithSensitiveColumnsHidden() {
        SchemaModel oldModel = model(table("customers", "id"));
        SchemaModel newModel = model(table("customers", "id"),
                table("sessions", "id", "api_token", "password", "note"));
        Selection current = Selection.defaults(oldModel);

        Selection adapted = RestoreSelection.adapted(current, oldModel, newModel);

        TableSelection sessions = adapted.forTable("sessions");
        assertThat(sessions.exposed()).isTrue();
        assertThat(sessions.hiddenColumns()).containsExactlyInAnyOrder("api_token", "password");
        assertThat(sessions.hiddenColumns()).doesNotContain("note");
    }

    @Test
    void hidesNewlyAddedSensitiveColumnsInExistingTables() {
        SchemaModel oldModel = model(table("customers", "id", "name"));
        SchemaModel newModel = model(table("customers", "id", "name", "api_token", "phone"));
        Selection current = Selection.defaults(oldModel);

        Selection adapted = RestoreSelection.adapted(current, oldModel, newModel);

        TableSelection customers = adapted.forTable("customers");
        assertThat(customers.hiddenColumns()).containsExactly("api_token");
        assertThat(customers.hiddenColumns()).doesNotContain("phone");
    }

    @Test
    void returnsNullWithoutCurrentSelectionOrNewModel() {
        SchemaModel schema = model(table("customers", "id"));

        assertThat(RestoreSelection.adapted(null, schema, schema)).isNull();
        assertThat(RestoreSelection.adapted(Selection.defaults(schema), schema, null)).isNull();
    }

    private static Selection selection(Map<String, TableSelection> tables) {
        return new Selection("public", new LinkedHashMap<>(tables));
    }

    private static SchemaModel model(TableInfo... tables) {
        return new SchemaModel("16.2", "public", List.of(tables), List.of());
    }

    private static TableInfo table(String name, String... columns) {
        List<ColumnInfo> infos = new ArrayList<>();
        int ordinal = 1;
        for (String column : columns) {
            infos.add(new ColumnInfo(column, ordinal++, "text", Types.VARCHAR, true, false, null,
                    null, List.of()));
        }
        return new TableInfo(name, null, infos, List.of(), List.of(), List.of(), -1);
    }
}
