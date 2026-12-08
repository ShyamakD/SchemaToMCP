package com.schematomcp.plan;

import com.schematomcp.model.SchemaModel;
import com.schematomcp.model.ToolDef;
import com.schematomcp.model.ToolPlan;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Tests for {@link ToolEdits}, the pure plan-editing helpers used by the Tool Map screen.
 */
class ToolEditsTest {

    private static final PlannerOptions OPTIONS =
            new PlannerOptions("shop-mcp", "com.example.shopmcp");

    @Test
    void renameReturnsCopyWithOnlyNameChanged() {
        ToolDef original = shopPlan().tools().get(0);
        String originalName = original.name();

        ToolDef renamed = ToolEdits.rename(original, "renamed_tool");

        assertThat(renamed.name()).isEqualTo("renamed_tool");
        assertThat(renamed).usingRecursiveComparison().ignoringFields("name").isEqualTo(original);
        assertThat(original.name()).isEqualTo(originalName);
    }

    @Test
    void describeChangesOnlyTitleAndDescription() {
        ToolDef original = shopPlan().tools().get(0);

        ToolDef described = ToolEdits.describe(original, "New title", "New description");

        assertThat(described.title()).isEqualTo("New title");
        assertThat(described.description()).isEqualTo("New description");
        assertThat(described).usingRecursiveComparison().ignoringFields("title", "description")
                .isEqualTo(original);
    }

    @Test
    void enableTogglesOnlyEnabledFlag() {
        ToolDef original = shopPlan().tools().get(0);
        assertThat(original.enabled()).isTrue();

        ToolDef disabled = ToolEdits.enable(original, false);

        assertThat(disabled.enabled()).isFalse();
        assertThat(disabled).usingRecursiveComparison().ignoringFields("enabled")
                .isEqualTo(original);
        assertThat(ToolEdits.enable(disabled, true).enabled()).isTrue();
    }

    @Test
    void nameErrorChecksValidityAndUniqueness() {
        List<ToolDef> tools = shopPlan().tools();

        assertThat(ToolEdits.nameError("brand_new_tool", tools, 0)).isEmpty();
        assertThat(ToolEdits.nameError(tools.get(0).name(), tools, 0)).isEmpty();
        assertThat(ToolEdits.nameError(tools.get(1).name(), tools, 0)).isPresent();
    }

    @Test
    void nameErrorRejectsMalformedNames() {
        List<ToolDef> tools = shopPlan().tools();
        List<String> invalid = List.of("Uppercase_name", "1starts_with_digit", "has space",
                "a".repeat(65));

        for (String candidate : invalid) {
            assertThat(ToolEdits.nameError(candidate, tools, 0)).as(candidate).isPresent();
        }
    }

    @Test
    void planErrorsIsEmptyForDefaultShopPlan() {
        assertThat(ToolEdits.planErrors(shopPlan())).isEmpty();
    }

    @Test
    void planErrorsReportsDuplicatedName() {
        ToolPlan plan = shopPlan();
        String shared = plan.tools().get(0).name();
        ToolPlan duplicated =
                ToolEdits.replace(plan, 1, ToolEdits.rename(plan.tools().get(1), shared));

        assertThat(ToolEdits.planErrors(duplicated)).hasSizeBetween(1, 2);
    }

    @Test
    void planErrorsReportsWhenEveryToolIsDisabled() {
        ToolPlan plan = shopPlan();
        ToolPlan disabled = ToolEdits.replaceAll(plan,
                plan.tools().stream().map(tool -> ToolEdits.enable(tool, false)).toList());

        List<String> errors = ToolEdits.planErrors(disabled);
        assertThat(errors).hasSize(1);
        assertThat(errors.get(0).toLowerCase()).containsAnyOf("enabl", "disabled");
    }

    @Test
    void planErrorsReportsInvalidName() {
        ToolPlan plan = shopPlan();
        ToolDef bad = ToolEdits.rename(plan.tools().get(0), "Bad Name");
        ToolPlan invalid = ToolEdits.replace(plan, 0, bad);
        assertThat(ToolEdits.planErrors(invalid)).hasSize(1);
    }

    @Test
    void replaceReturnsNewPlanWithoutMutatingOriginal() {
        ToolPlan original = shopPlan();
        List<ToolDef> before = List.copyOf(original.tools());
        ToolDef updated = ToolEdits.rename(before.get(0), "renamed_tool");

        ToolPlan replaced = ToolEdits.replace(original, 0, updated);

        assertThat(replaced).isNotSameAs(original);
        assertThat(replaced.tools().get(0)).isEqualTo(updated);
        assertThat(replaced.serverName()).isEqualTo(original.serverName());
        assertThat(replaced.javaPackage()).isEqualTo(original.javaPackage());
        assertThat(replaced.warnings()).isEqualTo(original.warnings());
        assertThat(original.tools()).isEqualTo(before);
    }

    @Test
    void replaceAllReturnsNewPlanWithoutMutatingOriginal() {
        ToolPlan original = shopPlan();
        List<ToolDef> before = List.copyOf(original.tools());
        List<ToolDef> allDisabled =
                before.stream().map(tool -> ToolEdits.enable(tool, false)).toList();

        ToolPlan replaced = ToolEdits.replaceAll(original, allDisabled);

        assertThat(replaced).isNotSameAs(original);
        assertThat(replaced.tools()).isEqualTo(allDisabled);
        assertThat(replaced.serverName()).isEqualTo(original.serverName());
        assertThat(replaced.warnings()).isEqualTo(original.warnings());
        assertThat(original.tools()).isEqualTo(before);
    }

    @Test
    void enabledCountCountsOnlyEnabledTools() {
        ToolPlan plan = shopPlan();
        assertThat(ToolEdits.enabledCount(plan)).isEqualTo(plan.tools().size());
        String first = plan.tools().get(0).name();
        ToolPlan single = ToolEdits.replaceAll(plan, plan.tools().stream()
                .map(tool -> ToolEdits.enable(tool, tool.name().equals(first))).toList());
        assertThat(ToolEdits.enabledCount(single)).isEqualTo(1);
        ToolPlan none = ToolEdits.replaceAll(plan,
                plan.tools().stream().map(tool -> ToolEdits.enable(tool, false)).toList());
        assertThat(ToolEdits.enabledCount(none)).isZero();
    }

    private static ToolPlan shopPlan() {
        SchemaModel model = ShopFixture.model();
        return ToolPlanner.plan(model, Selection.defaults(model), OPTIONS);
    }
}
