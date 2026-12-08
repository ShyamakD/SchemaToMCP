package com.schematomcp.plan;

import com.schematomcp.model.ParamDef;
import com.schematomcp.model.SchemaModel;
import com.schematomcp.model.ToolDef;
import com.schematomcp.model.ToolPlan;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * Golden-file test pinning the full rendered text of the shop tool plan.
 *
 * <p>Run with {@code -Dgolden.update=true} to (re)write the expected file. Without an existing
 * file the test fails with an instruction to regenerate it.</p>
 */
class ToolPlannerGoldenTest {

    private static final Path GOLDEN =
            Path.of("src", "test", "resources", "golden", "shop-plan.txt");
    private static final PlannerOptions OPTIONS =
            new PlannerOptions("shop-mcp", "com.example.shopmcp");

    @Test
    void matchesShopPlanGoldenFile() throws IOException {
        SchemaModel model = ShopFixture.model();
        ToolPlan plan = ToolPlanner.plan(model, Selection.defaults(model), OPTIONS);
        String rendered = render(plan);

        if (Boolean.getBoolean("golden.update")) {
            Files.createDirectories(GOLDEN.getParent());
            Files.writeString(GOLDEN, rendered, StandardCharsets.UTF_8);
            return;
        }

        if (!Files.exists(GOLDEN)) {
            fail("Golden file " + GOLDEN + " does not exist. "
                    + "Run tests with -Dgolden.update=true to create it.");
        }

        String expected = Files.readString(GOLDEN, StandardCharsets.UTF_8);
        assertThat(rendered).isEqualTo(expected);
    }

    private static String render(ToolPlan plan) {
        return plan.tools().stream()
                .map(ToolPlannerGoldenTest::render)
                .collect(Collectors.joining("\n\n"));
    }

    private static String render(ToolDef tool) {
        String params = tool.params().stream()
                .map(ParamDef::name)
                .collect(Collectors.joining(", "));
        return "name: " + tool.name() + "\n"
                + "kind: " + tool.kind() + "\n"
                + "params: " + params + "\n"
                + "sql:\n" + tool.sql();
    }
}
