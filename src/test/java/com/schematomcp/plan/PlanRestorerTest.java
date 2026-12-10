package com.schematomcp.plan;

import com.schematomcp.model.SchemaModel;
import com.schematomcp.model.ToolDef;
import com.schematomcp.model.ToolPlan;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests for {@link PlanRestorer}, which merges saved tool edits into a freshly planned tool set.
 */
class PlanRestorerTest {

    private static final PlannerOptions OPTIONS =
            new PlannerOptions("shop-mcp", "com.example.shopmcp");

    @Test
    void restoresRenamedDisabledAndDescribedToolsKeepingFreshQuery() {
        ToolPlan fresh = shopPlan();
        List<ToolDef> edited = new ArrayList<>(fresh.tools());
        edited.set(0, ToolEdits.rename(edited.get(0), "renamed_customer_lookup"));
        edited.set(1, ToolEdits.enable(edited.get(1), false));
        edited.set(2, ToolEdits.describe(edited.get(2), "Saved title", "Saved description"));
        ToolPlan saved = new ToolPlan("saved-server", "com.saved.pkg", edited, List.of("old"));

        PlanRestorer.Restored restored = PlanRestorer.restore(fresh, saved);

        assertThat(restored.editsRestored()).isEqualTo(3);
        assertThat(restored.missing()).isEmpty();
        assertThat(restored.added()).isEmpty();
        assertThat(restored.plan().serverName()).isEqualTo("saved-server");
        assertThat(restored.plan().javaPackage()).isEqualTo("com.saved.pkg");
        assertThat(restored.plan().warnings()).isEqualTo(fresh.warnings());
        for (int i = 0; i < fresh.tools().size(); i++) {
            ToolDef freshTool = fresh.tools().get(i);
            ToolDef savedTool = saved.tools().get(i);
            ToolDef result = restored.plan().tools().get(i);
            assertThat(result.name()).isEqualTo(savedTool.name());
            assertThat(result.title()).isEqualTo(savedTool.title());
            assertThat(result.description()).isEqualTo(savedTool.description());
            assertThat(result.enabled()).isEqualTo(savedTool.enabled());
            assertThat(result.sql()).isEqualTo(freshTool.sql());
            assertThat(result.params()).isEqualTo(freshTool.params());
        }
    }

    @Test
    void reportsSavedToolWhoseTableNoLongerExists() {
        ToolPlan fresh = shopPlan();
        List<ToolDef> savedTools = new ArrayList<>(fresh.tools());
        savedTools.add(withTable(fresh.tools().get(0), "legacy_widgets",
                "get_legacy_widget_by_id"));
        ToolPlan saved = new ToolPlan(fresh.serverName(), fresh.javaPackage(), savedTools,
                fresh.warnings());

        PlanRestorer.Restored restored = PlanRestorer.restore(fresh, saved);

        assertThat(restored.missing()).containsExactly("get_legacy_widget_by_id");
        assertThat(restored.added()).isEmpty();
        assertThat(restored.editsRestored()).isZero();
    }

    @Test
    void reportsFreshToolWithoutSavedCounterpartAndKeepsItAsPlanned() {
        ToolPlan saved = shopPlan();
        List<ToolDef> freshTools = new ArrayList<>(saved.tools());
        ToolDef extra = withTable(saved.tools().get(0), "new_widgets", "list_new_widgets");
        freshTools.add(extra);
        ToolPlan fresh = new ToolPlan(saved.serverName(), saved.javaPackage(), freshTools,
                saved.warnings());

        PlanRestorer.Restored restored = PlanRestorer.restore(fresh, saved);

        assertThat(restored.added()).containsExactly("list_new_widgets");
        assertThat(restored.missing()).isEmpty();
        assertThat(restored.editsRestored()).isZero();
        ToolDef result = restored.plan().tools().get(restored.plan().tools().size() - 1);
        assertThat(result).isEqualTo(extra);
        assertThat(result.enabled()).isTrue();
    }

    @Test
    void identicalPlansProduceNoEditsOrLists() {
        ToolPlan fresh = shopPlan();

        PlanRestorer.Restored restored = PlanRestorer.restore(fresh, fresh);

        assertThat(restored.editsRestored()).isZero();
        assertThat(restored.missing()).isEmpty();
        assertThat(restored.added()).isEmpty();
        assertThat(restored.plan()).isEqualTo(fresh);
    }

    @Test
    void nullSavedPlanReturnsFreshPlanUnchanged() {
        ToolPlan fresh = shopPlan();

        PlanRestorer.Restored restored = PlanRestorer.restore(fresh, null);

        assertThat(restored.plan()).isSameAs(fresh);
        assertThat(restored.editsRestored()).isZero();
        assertThat(restored.missing()).isEmpty();
        assertThat(restored.added()).isEmpty();
    }

    @Test
    void keepsSavedIdentityAndFreshToolOrder() {
        ToolPlan fresh = shopPlan();
        List<ToolDef> reversed = new ArrayList<>(fresh.tools());
        Collections.reverse(reversed);
        ToolPlan saved = new ToolPlan("reopened-server", "com.reopened",
                reversed.stream()
                        .map(tool -> ToolEdits.rename(tool, "saved_" + tool.name()))
                        .toList(),
                List.of("stale warning"));

        PlanRestorer.Restored restored = PlanRestorer.restore(fresh, saved);

        assertThat(restored.plan().serverName()).isEqualTo("reopened-server");
        assertThat(restored.plan().javaPackage()).isEqualTo("com.reopened");
        assertThat(restored.plan().warnings()).isEqualTo(fresh.warnings());
        List<String> expectedNames = fresh.tools().stream()
                .map(tool -> "saved_" + tool.name())
                .toList();
        assertThat(restored.plan().tools()).extracting(ToolDef::name)
                .containsExactlyElementsOf(expectedNames);
    }

    @Test
    void blankSavedIdentityFallsBackToFreshIdentity() {
        ToolPlan fresh = shopPlan();
        ToolPlan saved = new ToolPlan("  ", "", fresh.tools(), fresh.warnings());

        PlanRestorer.Restored restored = PlanRestorer.restore(fresh, saved);

        assertThat(restored.plan().serverName()).isEqualTo(fresh.serverName());
        assertThat(restored.plan().javaPackage()).isEqualTo(fresh.javaPackage());
    }

    @Test
    void nullSavedIdentityFallsBackToFreshIdentity() {
        ToolPlan fresh = shopPlan();
        ToolPlan saved = new ToolPlan(null, null, fresh.tools(), fresh.warnings());

        PlanRestorer.Restored restored = PlanRestorer.restore(fresh, saved);

        assertThat(restored.plan().serverName()).isEqualTo(fresh.serverName());
        assertThat(restored.plan().javaPackage()).isEqualTo(fresh.javaPackage());
    }

    private static ToolPlan shopPlan() {
        SchemaModel model = ShopFixture.model();
        return ToolPlanner.plan(model, Selection.defaults(model), OPTIONS);
    }

    @Test
    void refreshesGeneratedDescriptionWhenColumnsChangeButKeepsUserText() {
        String old = "Get one coupon by its id. Returns all exposed columns: id, code, valid_until."
                + " Returns an error if no row matches.";
        String fresh = "Get one coupon by its id. Returns all exposed columns: id, code."
                + " Returns an error if no row matches.";
        assertTrue(PlanRestorer.generatedFromSameTemplate(old, fresh));
        assertFalse(PlanRestorer.generatedFromSameTemplate("My own words.", fresh));
        assertFalse(PlanRestorer.generatedFromSameTemplate(
                "Find a coupon. Returns all exposed columns: id, code, valid_until.", fresh));
        assertFalse(PlanRestorer.generatedFromSameTemplate(null, fresh));
    }

    private static ToolDef withTable(ToolDef tool, String table, String name) {
        return new ToolDef(name, tool.title(), tool.description(), tool.kind(), table,
                tool.relatedTable(), tool.params(), tool.outputColumns(), tool.sql(),
                tool.returnsSingleRow(), tool.enabled());
    }
}
