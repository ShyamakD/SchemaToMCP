package com.schematomcp.codegen;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.schematomcp.core.CancellationToken;
import com.schematomcp.core.LogLevel;
import com.schematomcp.core.OutputOptions;
import com.schematomcp.core.ProgressListener;
import com.schematomcp.core.Stage;
import com.schematomcp.core.StageResult;
import com.schematomcp.io.Manifest;
import com.schematomcp.model.SchemaModel;
import com.schematomcp.model.ToolDef;
import com.schematomcp.model.ToolPlan;
import com.schematomcp.plan.PlannerOptions;
import com.schematomcp.plan.Selection;
import com.schematomcp.plan.ShopFixture;
import com.schematomcp.plan.ToolPlanner;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Tests rendering of the shop project into a temporary staging directory.
 */
class CodeGeneratorTest {

    private static final String SERVER_NAME = "shop-mcp";
    private static final String JAVA_PACKAGE = "com.example.shopmcp";

    @TempDir
    Path tempDir;

    private ExecutorService executor;

    @AfterEach
    void shutDownExecutor() {
        if (executor != null) {
            executor.shutdownNow();
        }
    }

    @Test
    void rendersShopProjectWithoutSecretsAndWithValidManifest() throws IOException {
        ThreadPoolExecutor pool = (ThreadPoolExecutor) Executors.newFixedThreadPool(4);
        pool.prestartAllCoreThreads();
        executor = pool;
        SchemaModel model = ShopFixture.model();
        ToolPlan plan = ToolPlanner.plan(model, Selection.defaults(model),
                new PlannerOptions(SERVER_NAME, JAVA_PACKAGE));
        OutputOptions options = new OutputOptions(tempDir.toString(), SERVER_NAME, JAVA_PACKAGE,
                "com.example", false);
        Path root = tempDir.resolve("generated");
        RecordingListener listener = new RecordingListener();

        List<Path> rendered = new CodeGenerator(executor)
                .render(plan, model, options, root, listener, new CancellationToken());

        assertThat(rendered).contains(
                Path.of("pom.xml"),
                Path.of("README.md"),
                Path.of(".env.example"),
                Path.of(".gitignore"),
                Path.of("src", "main", "java", "com", "example", "shopmcp", "McpServer.java"),
                Path.of("src", "main", "java", "com", "example", "shopmcp", "protocol", "JsonRpc.java"),
                Path.of("src", "main", "java", "com", "example", "shopmcp", "protocol", "McpDispatcher.java"),
                Path.of("src", "main", "java", "com", "example", "shopmcp", "transport", "StdioTransport.java"),
                Path.of("src", "main", "java", "com", "example", "shopmcp", "transport", "HttpTransport.java"),
                Path.of("src", "main", "java", "com", "example", "shopmcp", "transport", "ServerLimits.java"),
                Path.of("src", "main", "java", "com", "example", "shopmcp", "db", "Database.java"),
                Path.of("src", "main", "java", "com", "example", "shopmcp", "core", "Tool.java"),
                Path.of("src", "main", "java", "com", "example", "shopmcp", "core", "ToolSupport.java"),
                Path.of("src", "main", "java", "com", "example", "shopmcp", "tools", "ToolRegistry.java"),
                Path.of("src", "main", "java", "com", "example", "shopmcp", "tools", "CustomerTools.java"),
                Path.of("src", "main", "java", "com", "example", "shopmcp", "tools", "OrderItemTools.java"),
                Path.of("src", "main", "java", "com", "example", "shopmcp", "tools", "OrderTools.java"),
                Path.of("src", "main", "java", "com", "example", "shopmcp", "tools", "ProductTools.java"));
        assertThat(root.resolve("pom.xml")).exists();
        assertThat(root.resolve("README.md")).exists();
        assertThat(root.resolve(".env.example")).exists();
        assertThat(root.resolve(".gitignore")).exists();
        assertThat(root.resolve(".schematomcp/plan.json")).exists();
        assertThat(root.resolve(".schematomcp/manifest.json")).exists();
        assertThat(root.resolve("src/main/java/com/example/shopmcp/McpServer.java")).exists();
        assertThat(root.resolve("src/main/java/com/example/shopmcp/tools/CustomerTools.java")).exists();
        assertThat(root.resolve("src/main/java/com/example/shopmcp/tools/OrderTools.java")).exists();

        String pom = Files.readString(root.resolve("pom.xml"));
        assertThat(pom).contains("<groupId>com.example</groupId>");
        assertThat(pom).contains("<artifactId>shop-mcp</artifactId>");
        assertThat(pom).contains("<mainClass>com.example.shopmcp.McpServer</mainClass>");

        String readme = Files.readString(root.resolve("README.md"));
        assertThat(plan.tools()).hasSize(16);
        for (ToolDef tool : plan.tools()) {
            assertThat(readme).contains(tool.name());
        }

        for (Path file : regularFiles(root)) {
            String content = Files.readString(file);
            assertThat(content).doesNotContain("password_hash");
            assertThat(content).doesNotContain("jdbc:postgresql://shop:shop@");
            assertThat(content).doesNotContain("?password=");
        }

        assertThat(Manifest.verify(root)).isEmpty();
        assertThat(listener.renderThreads).hasSizeGreaterThan(1);
        assertThat(listener.lastResult).isEqualTo(StageResult.SUCCESS);
    }

    @Test
    void cancelledBeforeStartThrowsAndWritesNothing() {
        executor = Executors.newFixedThreadPool(2);
        SchemaModel model = ShopFixture.model();
        ToolPlan plan = ToolPlanner.plan(model, Selection.defaults(model),
                new PlannerOptions(SERVER_NAME, JAVA_PACKAGE));
        OutputOptions options = new OutputOptions(tempDir.toString(), SERVER_NAME, JAVA_PACKAGE,
                "com.example", false);
        Path root = tempDir.resolve("cancelled");
        CancellationToken token = new CancellationToken();
        token.cancel();

        assertThatThrownBy(() -> new CodeGenerator(executor)
                .render(plan, model, options, root, new RecordingListener(), token))
                .isInstanceOf(CancellationException.class);

        assertThat(root).doesNotExist();
    }

    private static List<Path> regularFiles(Path root) throws IOException {
        try (Stream<Path> stream = Files.walk(root)) {
            return stream.filter(Files::isRegularFile).toList();
        }
    }

    private static final class RecordingListener implements ProgressListener {

        private final Set<String> renderThreads = ConcurrentHashMap.newKeySet();
        private volatile StageResult lastResult;

        @Override
        public void stageStarted(Stage stage, int totalUnits) {
        }

        @Override
        public void unitCompleted(Stage stage, String unitName) {
            if (stage == Stage.RENDER) {
                renderThreads.add(Thread.currentThread().getName());
            }
        }

        @Override
        public void log(LogLevel level, String message) {
        }

        @Override
        public void stageFinished(Stage stage, StageResult result) {
            if (stage == Stage.RENDER) {
                lastResult = result;
            }
        }
    }
}
