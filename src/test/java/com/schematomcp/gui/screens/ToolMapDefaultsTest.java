package com.schematomcp.gui.screens;

import static org.assertj.core.api.Assertions.assertThat;

import com.schematomcp.core.OutputOptions;
import com.schematomcp.core.PlanFile;
import com.schematomcp.gui.WizardState;
import com.schematomcp.model.SchemaModel;
import com.schematomcp.model.ToolPlan;
import com.schematomcp.plan.PlannerOptions;
import com.schematomcp.plan.Selection;
import com.schematomcp.plan.ShopFixture;
import com.schematomcp.plan.ToolPlanner;
import java.nio.file.Path;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Tests planning defaults and restore handling without starting the JavaFX toolkit.
 */
class ToolMapDefaultsTest {

    private final ExecutorService executor = Executors.newSingleThreadExecutor();

    @AfterEach
    void shutdownExecutor() {
        executor.shutdownNow();
    }

    @Test
    void planForBuildsToolsWhenNoPlanExists() {
        WizardState state = stateWithModel();

        ToolPlan plan = ToolMapDefaults.planFor(state, null);

        assertThat(plan).isNotNull();
        assertThat(plan.tools()).isNotEmpty();
    }

    @Test
    void planForPrefersSavedServerNameOnReopen() {
        WizardState state = stateWithModel();
        ToolPlan saved = savedPlan("shop-mcp", "shopmcp");
        state.restore().set(planFile(saved, Path.of("target", "unused")));

        ToolPlan plan = ToolMapDefaults.planFor(state, null);

        assertThat(plan).isNotNull();
        assertThat(plan.serverName()).isEqualTo("shop-mcp");
    }

    @Test
    void applyRestoreBuildsPlanAndDetectsDrift(@TempDir Path outputDir) {
        WizardState state = stateWithModel();
        ToolPlan saved = savedPlan("shop-mcp", "shopmcp");
        state.restore().set(planFile(saved, outputDir));

        ToolPlan fresh = ToolMapDefaults.planFor(state, null);
        ToolPlan restored = RestoreNotice.applyRestore(state, fresh);

        assertThat(restored).isNotNull();
        assertThat(state.plan().get()).isNotNull();
        assertThat(state.drift().get()).isNotNull();
    }

    private WizardState stateWithModel() {
        SchemaModel model = ShopFixture.model();
        WizardState state = new WizardState(executor);
        state.model().set(model);
        state.schema().set(model.schemaName());
        return state;
    }

    private static ToolPlan savedPlan(String serverName, String javaPackage) {
        SchemaModel model = ShopFixture.model();
        return ToolPlanner.plan(model, Selection.defaults(model),
                new PlannerOptions(serverName, javaPackage));
    }

    private static PlanFile planFile(ToolPlan plan, Path outputDir) {
        SchemaModel model = ShopFixture.model();
        OutputOptions output = new OutputOptions(outputDir.toString(), plan.serverName(),
                plan.javaPackage(), "com.example", false);
        return new PlanFile("1", "jdbc:postgresql://localhost/shop", "shop",
                model.schemaName(), Selection.defaults(model), plan, output);
    }
}
