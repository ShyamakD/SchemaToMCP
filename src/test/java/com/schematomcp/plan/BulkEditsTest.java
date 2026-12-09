package com.schematomcp.plan;

import com.schematomcp.model.SchemaModel;
import com.schematomcp.model.ToolDef;
import com.schematomcp.model.ToolPlan;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Tests for the bulk-enable helpers of {@link ToolEdits}: {@code enableMany} and {@code enableOnly}.
 */
class BulkEditsTest {

    private static final PlannerOptions OPTIONS =
            new PlannerOptions("shop-mcp", "com.example.shopmcp");
    private static final ToolPlan SHOP = shopPlan();
    private static final List<String> NAMES = SHOP.tools().stream().map(ToolDef::name).toList();

    @Test
    void enableManyDisablesExactlyTheNamedToolsAndKeepsOrder() {
        Set<String> three = Set.of(NAMES.get(0), NAMES.get(5), NAMES.get(15));

        ToolPlan edited = ToolEdits.enableMany(SHOP, three, false);

        assertThat(edited).isNotSameAs(SHOP);
        assertThat(edited.tools()).extracting(ToolDef::name).containsExactlyElementsOf(NAMES);
        assertThat(edited.tools()).allSatisfy(tool ->
                assertThat(tool.enabled()).isEqualTo(!three.contains(tool.name())));
        assertThat(ToolEdits.enabledCount(edited)).isEqualTo(13);
    }

    @Test
    void enableManyRestoresPreviouslyDisabledTools() {
        Set<String> three = Set.of(NAMES.get(1), NAMES.get(9), NAMES.get(14));

        ToolPlan disabled = ToolEdits.enableMany(SHOP, three, false);
        ToolPlan restored = ToolEdits.enableMany(disabled, three, true);

        assertThat(restored.tools()).isEqualTo(SHOP.tools());
        assertThat(ToolEdits.enabledCount(restored)).isEqualTo(16);
    }

    @Test
    void enableManyIgnoresUnknownNames() {
        ToolPlan edited = ToolEdits.enableMany(SHOP, Set.of(NAMES.get(2), "no_such_tool"), false);

        assertThat(edited.tools().get(2).enabled()).isFalse();
        assertThat(edited.tools()).extracting(ToolDef::name).containsExactlyElementsOf(NAMES);
        assertThat(ToolEdits.enabledCount(edited)).isEqualTo(15);
    }

    @Test
    void enableManyReturnsSameInstanceForEmptySet() {
        assertThat(ToolEdits.enableMany(SHOP, Set.of(), false)).isSameAs(SHOP);
        assertThat(ToolEdits.enableMany(SHOP, Set.of(), true)).isSameAs(SHOP);
    }

    @Test
    void enableManyReturnsSameInstanceWhenAlreadyInRequestedState() {
        Set<String> three = Set.of(NAMES.get(3), NAMES.get(4), NAMES.get(10));

        assertThat(ToolEdits.enableMany(SHOP, three, true)).isSameAs(SHOP);
    }

    @Test
    void enableOnlyWithSingleNameEnablesOnlyThatTool() {
        String only = NAMES.get(3);

        ToolPlan edited = ToolEdits.enableOnly(SHOP, Set.of(only));

        assertThat(edited.tools()).filteredOn(tool -> tool.enabled())
                .extracting(ToolDef::name).containsExactly(only);
        assertThat(edited.tools()).filteredOn(tool -> !tool.enabled()).hasSize(15);
        assertThat(ToolEdits.enabledCount(edited)).isEqualTo(1);
    }

    @Test
    void enableOnlyWithSeveralNamesEnablesExactlyThoseTools() {
        Set<String> several = Set.of(NAMES.get(2), NAMES.get(7), NAMES.get(11));

        ToolPlan edited = ToolEdits.enableOnly(SHOP, several);

        assertThat(edited.tools()).filteredOn(tool -> tool.enabled())
                .extracting(ToolDef::name).containsExactlyInAnyOrderElementsOf(several);
        assertThat(ToolEdits.enabledCount(edited)).isEqualTo(3);
    }

    @Test
    void enableOnlyWithEmptySetDisablesEveryTool() {
        ToolPlan edited = ToolEdits.enableOnly(SHOP, Set.of());

        assertThat(edited.tools()).allSatisfy(tool -> assertThat(tool.enabled()).isFalse());
        assertThat(ToolEdits.enabledCount(edited)).isZero();
    }

    @Test
    void bulkEditsPreserveEveryToolFieldExceptEnabled() {
        Set<String> some = Set.of(NAMES.get(0), NAMES.get(6), NAMES.get(12));

        for (ToolPlan edited : List.of(ToolEdits.enableMany(SHOP, some, false),
                ToolEdits.enableOnly(SHOP, some))) {
            assertThat(edited.tools()).hasSameSizeAs(SHOP.tools());
            for (int i = 0; i < SHOP.tools().size(); i++) {
                ToolDef before = SHOP.tools().get(i);
                ToolDef after = edited.tools().get(i);
                assertThat(after.name()).isEqualTo(before.name());
                assertThat(after.title()).isEqualTo(before.title());
                assertThat(after.description()).isEqualTo(before.description());
                assertThat(after.sql()).isEqualTo(before.sql());
                assertThat(after.params()).isEqualTo(before.params());
            }
        }
    }

    @Test
    void enabledCountAgreesWithTheEditedFlags() {
        Set<String> some = Set.of(NAMES.get(4), NAMES.get(8), NAMES.get(13));

        assertThat(ToolEdits.enabledCount(ToolEdits.enableMany(SHOP, some, false)))
                .isEqualTo(13);
        assertThat(ToolEdits.enabledCount(ToolEdits.enableOnly(SHOP, some))).isEqualTo(3);
        assertThat(ToolEdits.enabledCount(ToolEdits.enableOnly(SHOP, Set.of()))).isZero();
        assertThat(ToolEdits.enabledCount(ToolEdits.enableMany(SHOP, Set.of(), true))).isEqualTo(16);
    }

    private static ToolPlan shopPlan() {
        SchemaModel model = ShopFixture.model();
        return ToolPlanner.plan(model, Selection.defaults(model), OPTIONS);
    }
}
