package com.schematomcp.ai;

import static org.assertj.core.api.Assertions.assertThat;

import com.schematomcp.core.CancellationToken;
import com.schematomcp.core.ProgressListener;
import com.schematomcp.model.SchemaModel;
import com.schematomcp.model.ToolDef;
import com.schematomcp.model.ToolPlan;
import com.schematomcp.plan.PlannerOptions;
import com.schematomcp.plan.Selection;
import com.schematomcp.plan.ShopFixture;
import com.schematomcp.plan.ToolPlanner;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

class DescriptionEnhancerTest {

    private static final SchemaModel MODEL = ShopFixture.model();
    private static final ToolPlan PLAN = ToolPlanner.plan(MODEL, Selection.defaults(MODEL),
            new PlannerOptions("shop-mcp", "com.example.shopmcp"));

    @Test
    void goodJsonChangesOnlyTitleAndDescriptionOfOneTable() {
        List<ToolDef> customers = PLAN.tools().stream()
                .filter(tool -> tool.table().equals("customers")).toList();
        EnhanceResult result = enhance(answering(prompt -> tableName(prompt).equals("customers")
                ? toolsJson(customers) : "{\"tools\":[]}"), 4);

        assertThat(result.tablesSucceeded()).isEqualTo(4);
        assertThat(result.tablesFailed()).isZero();
        assertThat(result.changes()).extracting(Change::toolName)
                .containsExactlyElementsOf(customers.stream().map(ToolDef::name).toList());
        assertThat(result.plan().tools()).filteredOn(tool -> !tool.table().equals("customers"))
                .containsExactlyElementsOf(PLAN.tools().stream()
                        .filter(tool -> !tool.table().equals("customers")).toList());
        assertThat(result.plan().tools()).filteredOn(tool -> tool.table().equals("customers"))
                .allSatisfy(tool -> {
                    ToolDef old = find(PLAN, tool.name());
                    assertThat(tool.title()).isEqualTo("Enhanced " + tool.name());
                    assertThat(tool.description()).isEqualTo("Enhanced description " + tool.name());
                    assertThat(tool.params()).isEqualTo(old.params());
                    assertThat(tool.sql()).isEqualTo(old.sql());
                    assertThat(tool.kind()).isEqualTo(old.kind());
                    assertThat(tool.enabled()).isEqualTo(old.enabled());
                });
    }

    @Test
    void ignoresUnknownToolNames() {
        EnhanceResult result = enhance(answering(prompt ->
                "{\"tools\":[{\"name\":\"not_a_tool\",\"title\":\"X\",\"description\":\"Y\"}]}"), 4);

        assertThat(result.changes()).isEmpty();
        assertThat(result.plan()).isEqualTo(PLAN);
        assertThat(result.tablesFailed()).isZero();
    }

    @Test
    void invalidJsonKeepsDeterministicTextAndCountsFailures() {
        EnhanceResult result = enhance(answering(prompt -> "this is not json"), 4);

        assertThat(result.tablesSucceeded()).isZero();
        assertThat(result.tablesFailed()).isEqualTo(4);
        assertThat(result.changes()).isEmpty();
        assertThat(result.plan()).isEqualTo(PLAN);
    }

    @Test
    void acceptsJsonInsideMarkdownFence() {
        String fenced = "```json\n{\"tools\":[{\"name\":\"list_customers\","
                + "\"title\":\"List customers\",\"description\":\"All customers\"}]}\n```";
        EnhanceResult result = enhance(answering(prompt -> fenced), 4);

        ToolDef tool = find(result.plan(), "list_customers");
        assertThat(tool.title()).isEqualTo("List customers");
        assertThat(tool.description()).isEqualTo("All customers");
    }

    @Test
    void stripsMarkdownAndEnforcesTitleAndDescriptionLimits() {
        String longText = "chunk000 ".repeat(90);
        String title = "**Get** `customer` [details](https://example.com) _by_ #id " + longText;
        String description = "**bold** " + longText;
        EnhanceResult result = enhance(answering(prompt -> "{\"tools\":[{\"name\":"
                + "\"get_customer_by_id\",\"title\":\"" + title + "\",\"description\":\""
                + description + "\"}]}"), 4);

        ToolDef tool = find(result.plan(), "get_customer_by_id");
        assertThat(tool.title()).startsWith("Get customer details by id")
                .doesNotContain("`", "*", "#");
        assertThat(tool.title().length()).isLessThanOrEqualTo(60);
        assertThat(tool.description()).startsWith("bold chunk000")
                .doesNotContain("`", "*", "#");
        assertThat(tool.description().length()).isLessThanOrEqualTo(400);
        assertThat(tool.description()).matches("bold chunk000( chunk\\d{3})+");
    }

    @Test
    void sendsOneRequestPerTableWithEnabledToolsAndNoRowData() {
        List<String> prompts = Collections.synchronizedList(new ArrayList<>());
        enhance((system, user) -> {
            prompts.add(user);
            return CompletableFuture.completedFuture("{\"tools\":[]}");
        }, 4);

        assertThat(prompts).hasSize(4);
        assertThat(prompts.stream().map(DescriptionEnhancerTest::tableName))
                .containsExactlyInAnyOrder("customers", "order_items", "orders", "products");
        assertThat(prompts).allSatisfy(prompt ->
                assertThat(prompt).doesNotContain("customer1@example.com"));
    }

    @Test
    void runsAtMostMaxConcurrentRequestsInParallel() {
        AtomicInteger inFlight = new AtomicInteger();
        AtomicInteger highWater = new AtomicInteger();
        AiClient fake = (system, user) -> {
            highWater.accumulateAndGet(inFlight.incrementAndGet(), Math::max);
            try {
                Thread.sleep(150);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            inFlight.decrementAndGet();
            return CompletableFuture.completedFuture("{\"tools\":[]}");
        };

        EnhanceResult result = enhance(fake, 2);

        assertThat(result.tablesSucceeded()).isEqualTo(4);
        assertThat(highWater.get()).isLessThanOrEqualTo(2);
    }

    private static EnhanceResult enhance(AiClient client, int maxConcurrent) {
        return new DescriptionEnhancer(client, maxConcurrent)
                .enhance(PLAN, MODEL, ProgressListener.NOOP, new CancellationToken());
    }

    private static AiClient answering(Function<String, String> answer) {
        return (system, user) -> CompletableFuture.completedFuture(answer.apply(user));
    }

    private static String tableName(String prompt) {
        int start = prompt.indexOf("Table: ") + "Table: ".length();
        return prompt.substring(start, prompt.indexOf('\n', start));
    }

    private static String toolsJson(List<ToolDef> tools) {
        return tools.stream()
                .map(tool -> "{\"name\":\"" + tool.name() + "\",\"title\":\"Enhanced "
                        + tool.name() + "\",\"description\":\"Enhanced description "
                        + tool.name() + "\"}")
                .collect(Collectors.joining(",", "{\"tools\":[", "]}"));
    }

    private static ToolDef find(ToolPlan plan, String name) {
        return plan.tools().stream().filter(tool -> tool.name().equals(name)).findFirst()
                .orElseThrow(() -> new AssertionError("missing tool: " + name));
    }
}
