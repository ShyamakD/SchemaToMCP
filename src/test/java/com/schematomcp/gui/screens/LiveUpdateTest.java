package com.schematomcp.gui.screens;

import static org.assertj.core.api.Assertions.assertThat;

import com.schematomcp.gui.WizardState;
import com.schematomcp.model.ColumnInfo;
import com.schematomcp.model.IndexInfo;
import com.schematomcp.model.SchemaModel;
import com.schematomcp.model.TableInfo;
import com.schematomcp.model.UniqueConstraintInfo;
import com.schematomcp.model.ToolDef;
import com.schematomcp.model.ToolKind;
import com.schematomcp.model.ToolPlan;
import com.schematomcp.plan.PlannerOptions;
import com.schematomcp.plan.Selection;
import com.schematomcp.plan.ToolPlanner;
import java.sql.Types;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * Unit tests for {@link LiveUpdate}.
 *
 * <p>{@link LiveUpdate#apply(WizardState, SchemaModel, SchemaModel)} only touches
 * {@link WizardState} properties, so these tests run without starting the JavaFX toolkit.</p>
 */
class LiveUpdateTest {

    private final ExecutorService executor = Executors.newSingleThreadExecutor();

    @AfterEach
    void shutdownExecutor() {
        executor.shutdownNow();
    }

    @Test
    void appliesChangeKeepingEditsDroppingRemovedToolsAndAddingNewTables() {
        SchemaModel oldModel = model(table("customers", "id", "email", "name"));
        SchemaModel newModel = model(table("customers", "id", "name"),
                table("audit_log", "id", "api_token", "action"));
        WizardState state = stateFor(oldModel);

        ToolPlan planned = state.plan().get();
        ToolDef getByPk = planned.tools().stream()
                .filter(tool -> tool.kind() == ToolKind.GET_BY_PK
                        && "customers".equals(tool.table()))
                .findFirst()
                .orElseThrow(() -> new AssertionError("no GET_BY_PK tool for customers"));
        String emailTool = planned.tools().stream()
                .filter(tool -> tool.params().stream()
                        .anyMatch(param -> "email".equals(param.column())))
                .map(ToolDef::name)
                .findFirst()
                .orElseThrow(() -> new AssertionError("no tool uses customers.email"));
        ToolPlan edited = withDescription(planned, getByPk.name(), "My own description");
        state.plan().set(edited);
        state.liveRevision().set(4);

        LiveUpdate.Outcome outcome = LiveUpdate.apply(state, oldModel, newModel);

        ToolPlan merged = state.plan().get();
        assertThat(merged).isSameAs(outcome.plan());
        assertThat(merged.tools()).anySatisfy(tool -> {
            assertThat(tool.name()).isEqualTo(getByPk.name());
            assertThat(tool.description()).isEqualTo("My own description");
        });
        assertThat(merged.tools()).extracting(ToolDef::name).doesNotContain(emailTool);
        assertThat(merged.tools()).noneMatch(tool -> tool.params().stream()
                .anyMatch(param -> "email".equals(param.column())));
        assertThat(merged.tools()).anyMatch(tool -> "audit_log".equals(tool.table()));

        assertThat(state.model().get()).isSameAs(newModel);
        assertThat(state.selection().get().hidden("audit_log")).containsExactly("api_token");
        assertThat(state.drift().get().breaking()).anySatisfy(item -> {
            assertThat(item.table()).isEqualTo("customers");
            assertThat(item.column()).isEqualTo("email");
            assertThat(item.message()).isEqualTo("column removed");
            assertThat(item.affectedTools()).contains(emailTool);
        });
        assertThat(state.notice().get())
                .startsWith("Database changed at")
                .contains("customers.email removed", "audit_log added");
        assertThat(state.liveRevision().get()).isEqualTo(5);
        assertThat(outcome.notice()).isEqualTo(state.notice().get());
    }

    private WizardState stateFor(SchemaModel model) {
        WizardState state = new WizardState(executor);
        state.model().set(model);
        state.schema().set(model.schemaName());
        Selection selection = Selection.defaults(model);
        state.selection().set(selection);
        state.plan().set(ToolPlanner.plan(model, selection,
                new PlannerOptions("shop-mcp", "com.example.shopmcp")));
        return state;
    }

    private static ToolPlan withDescription(ToolPlan plan, String toolName, String description) {
        List<ToolDef> tools = new ArrayList<>();
        for (ToolDef tool : plan.tools()) {
            tools.add(tool.name().equals(toolName)
                    ? new ToolDef(tool.name(), tool.title(), description, tool.kind(),
                            tool.table(), tool.relatedTable(), tool.params(),
                            tool.outputColumns(), tool.sql(), tool.returnsSingleRow(),
                            tool.enabled())
                    : tool);
        }
        return new ToolPlan(plan.serverName(), plan.javaPackage(), tools, plan.warnings());
    }

    private static SchemaModel model(TableInfo... tables) {
        return new SchemaModel("16.2", "public", List.of(tables), List.of());
    }

    private static TableInfo table(String name, String... columns) {
        List<ColumnInfo> infos = new ArrayList<>();
        int ordinal = 1;
        for (String column : columns) {
            if ("id".equals(column)) {
                infos.add(new ColumnInfo(column, ordinal++, "int8", Types.BIGINT, false, true,
                        null, null, List.of()));
            } else {
                infos.add(new ColumnInfo(column, ordinal++, "text", Types.VARCHAR, true, false,
                        null, null, List.of()));
            }
        }
        List<UniqueConstraintInfo> uniqueConstraints = new ArrayList<>();
        List<IndexInfo> indexes = new ArrayList<>();
        if ("customers".equals(name) && List.of(columns).contains("email")) {
            uniqueConstraints.add(new UniqueConstraintInfo("customers_email_key",
                    List.of("email")));
            indexes.add(new IndexInfo("customers_email_key", List.of("email"), true));
        }
        return new TableInfo(name, null, infos, List.of("id"), uniqueConstraints, indexes, -1);
    }
}
