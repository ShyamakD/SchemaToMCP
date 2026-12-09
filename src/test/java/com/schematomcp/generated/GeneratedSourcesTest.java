package com.schematomcp.generated;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.schematomcp.codegen.CodeGenerator;
import com.schematomcp.core.CancellationToken;
import com.schematomcp.core.OutputOptions;
import com.schematomcp.core.ProgressListener;
import com.schematomcp.io.Manifest;
import com.schematomcp.model.CompileReport;
import com.schematomcp.model.SchemaModel;
import com.schematomcp.model.ToolDef;
import com.schematomcp.model.ToolPlan;
import com.schematomcp.plan.PlannerOptions;
import com.schematomcp.plan.Selection;
import com.schematomcp.plan.ShopFixture;
import com.schematomcp.plan.ToolPlanner;
import com.schematomcp.validate.CompileChecker;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Renders the shop project from the sample fixture and checks the generated sources without
 * needing Docker or a database.
 */
class GeneratedSourcesTest {

    private static final String SERVER_NAME = "shop-mcp";
    private static final String JAVA_PACKAGE = "com.example.shopmcp";
    private static final String PACKAGE_PATH = "com/example/shopmcp";

    private static final List<String> EXPECTED_FILES = List.of(
            "pom.xml",
            "README.md",
            ".env.example",
            ".gitignore",
            ".schematomcp/plan.json",
            ".schematomcp/manifest.json",
            "src/main/java/" + PACKAGE_PATH + "/McpServer.java",
            "src/main/java/" + PACKAGE_PATH + "/protocol/JsonRpc.java",
            "src/main/java/" + PACKAGE_PATH + "/protocol/McpDispatcher.java",
            "src/main/java/" + PACKAGE_PATH + "/transport/StdioTransport.java",
            "src/main/java/" + PACKAGE_PATH + "/transport/HttpTransport.java",
            "src/main/java/" + PACKAGE_PATH + "/transport/ServerLimits.java",
            "src/main/java/" + PACKAGE_PATH + "/db/Database.java",
            "src/main/java/" + PACKAGE_PATH + "/core/Tool.java",
            "src/main/java/" + PACKAGE_PATH + "/core/ToolSupport.java",
            "src/main/java/" + PACKAGE_PATH + "/tools/ToolRegistry.java",
            "src/main/java/" + PACKAGE_PATH + "/tools/CustomerTools.java",
            "src/main/java/" + PACKAGE_PATH + "/tools/OrderItemTools.java",
            "src/main/java/" + PACKAGE_PATH + "/tools/OrderTools.java",
            "src/main/java/" + PACKAGE_PATH + "/tools/ProductTools.java");

    @TempDir
    Path tempDir;

    @Test
    void rendersEveryEnabledToolWithoutSecretsAndCompiles() throws IOException {
        ExecutorService executor = Executors.newFixedThreadPool(4);
        try {
            SchemaModel model = ShopFixture.model();
            ToolPlan plan = shopPlan(model);
            Path staging = render(plan, model, tempDir.resolve("staging"), tempDir.resolve("out"),
                    executor);

            for (String relative : EXPECTED_FILES) {
                assertThat(staging.resolve(relative)).as(relative).exists();
            }

            for (Path file : regularFiles(staging)) {
                assertThat(Files.readString(file)).as(file.toString())
                        .doesNotContain("password_hash");
            }

            assertThat(Manifest.verify(staging)).isEmpty();

            for (ToolDef tool : plan.tools()) {
                if (!tool.enabled()) {
                    continue;
                }
                Path source = staging.resolve("src/main/java/" + PACKAGE_PATH + "/tools/"
                        + toolsSource(tool.table()));
                assertThat(source).as(tool.name()).exists();
                String content = Files.readString(source);
                assertThat(content).as(tool.name()).contains(tool.name());
                for (String line : tool.sql().split("\n")) {
                    if (!line.isBlank()) {
                        assertThat(compact(content)).as("%s SQL: %s", tool.name(), line)
                                .contains(compact(line));
                    }
                }
            }

            assumeTrue(CompileChecker.isCompilerAvailable(), "No system Java compiler");
            CompileReport report = new CompileChecker().check(staging, ProgressListener.NOOP);
            assertThat(report.ok()).as(String.join("\n", report.diagnostics())).isTrue();
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void omitsToolCopiedWithEnabledFalse() throws IOException {
        ExecutorService executor = Executors.newFixedThreadPool(4);
        try {
            SchemaModel model = ShopFixture.model();
            ToolPlan plan = shopPlan(model);
            ToolDef disabled = plan.tools().stream()
                    .filter(ToolDef::enabled)
                    .filter(tool -> plan.tools().stream().noneMatch(other ->
                            !other.name().equals(tool.name())
                                    && (other.name().contains(tool.name())
                                    || tool.name().contains(other.name()))))
                    .findFirst()
                    .orElseThrow();
            List<ToolDef> tools = plan.tools().stream()
                    .map(tool -> tool.name().equals(disabled.name())
                            ? new ToolDef(tool.name(), tool.title(), tool.description(),
                                    tool.kind(), tool.table(), tool.relatedTable(), tool.params(),
                                    tool.outputColumns(), tool.sql(), tool.returnsSingleRow(), false)
                            : tool)
                    .toList();
            ToolPlan disabledPlan = new ToolPlan(plan.serverName(), plan.javaPackage(), tools,
                    plan.warnings());

            Path staging = render(disabledPlan, model, tempDir.resolve("staging-disabled"),
                    tempDir.resolve("out-disabled"), executor);

            for (Path file : javaFiles(staging)) {
                assertThat(Files.readString(file)).as(file.toString())
                        .doesNotContain("\"" + disabled.name() + "\"");
            }
        } finally {
            executor.shutdownNow();
        }
    }

    private static ToolPlan shopPlan(SchemaModel model) {
        ToolPlan plan = ToolPlanner.plan(model, Selection.defaults(model),
                new PlannerOptions(SERVER_NAME, JAVA_PACKAGE));
        assertThat(plan.tools()).hasSize(16);
        return plan;
    }

    private Path render(ToolPlan plan, SchemaModel model, Path staging, Path out,
                        ExecutorService executor) throws IOException {
        List<Path> rendered = new CodeGenerator(executor).render(plan, model,
                new OutputOptions(out.toString(), SERVER_NAME, JAVA_PACKAGE, "com.example", false),
                staging, ProgressListener.NOOP, new CancellationToken());
        assertThat(rendered).isNotEmpty();
        return staging;
    }

    private static String toolsSource(String table) {
        return switch (table) {
            case "customers" -> "CustomerTools.java";
            case "order_items" -> "OrderItemTools.java";
            case "orders" -> "OrderTools.java";
            case "products" -> "ProductTools.java";
            default -> throw new AssertionError("Unexpected table: " + table);
        };
    }

    /**
     * Collapses whitespace and drops Java string syntax (quotes, escapes, concatenation) so SQL
     * text can be matched whether it is rendered as a literal or a text block.
     */
    private static String compact(String text) {
        String normalized = text.replace("\\n", " ").replace("\\r", " ").replace("\\t", " ");
        StringBuilder out = new StringBuilder(normalized.length());
        boolean pendingSpace = false;
        for (int i = 0; i < normalized.length(); i++) {
            char c = normalized.charAt(i);
            if (c == '\\' || c == '"' || c == '+' || Character.isWhitespace(c)) {
                pendingSpace = out.length() > 0;
                continue;
            }
            if (pendingSpace) {
                out.append(' ');
                pendingSpace = false;
            }
            out.append(c);
        }
        return out.toString();
    }

    private static List<Path> javaFiles(Path root) throws IOException {
        try (Stream<Path> stream = Files.walk(root.resolve("src/main/java"))) {
            return stream.filter(Files::isRegularFile)
                    .filter(file -> file.getFileName().toString().endsWith(".java"))
                    .toList();
        }
    }

    private static List<Path> regularFiles(Path root) throws IOException {
        try (Stream<Path> stream = Files.walk(root)) {
            return stream.filter(Files::isRegularFile).toList();
        }
    }
}
