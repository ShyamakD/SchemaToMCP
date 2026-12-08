package com.schematomcp.plan;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.schematomcp.model.SchemaModel;
import com.schematomcp.model.ToolDef;
import com.schematomcp.model.ToolPlan;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Tests {@link InputSchemas} against the shop plan: strict object schemas, pagination bounds,
 * enum labels, model max lengths, required parameters, hidden columns and pretty printing.
 */
class InputSchemasTest {

    private static final SchemaModel MODEL = ShopFixture.model();
    private static final ToolPlan PLAN = ToolPlanner.plan(MODEL, Selection.defaults(MODEL),
            new PlannerOptions("shop-mcp", "com.example.shopmcp"));
    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Test
    void getByPkSchemaIsAStrictObjectRequiringTheKey() {
        ObjectNode schema = schema("get_customer_by_id");

        assertThat(schema.path("type").asText()).isEqualTo("object");
        assertThat(schema.has("additionalProperties")).isTrue();
        assertThat(schema.get("additionalProperties").asBoolean()).isFalse();
        assertThat(required(schema)).containsExactly("id");
        assertThat(schema.path("properties").path("id").path("type").asText())
                .isEqualTo("integer");
    }

    @Test
    void listSchemaHasPaginationBoundsAndDefaults() {
        ObjectNode schema = schema("list_customers");
        JsonNode limit = schema.path("properties").path("limit");
        JsonNode offset = schema.path("properties").path("offset");

        assertThat(required(schema)).isEmpty();
        assertThat(limit.path("minimum").asInt()).isEqualTo(1);
        assertThat(limit.path("maximum").asInt()).isEqualTo(100);
        assertThat(limit.path("default").asInt()).isEqualTo(25);
        assertThat(offset.path("minimum").asInt()).isZero();
        assertThat(offset.path("maximum").asInt()).isEqualTo(100000);
        assertThat(offset.path("default").asInt()).isZero();
    }

    @Test
    void enumParamUsesModelLabelsAsEnum() {
        JsonNode status = schema("list_orders_by_status").path("properties").path("status");

        assertThat(status.has("enum")).isTrue();
        List<String> labels = new ArrayList<>();
        status.path("enum").forEach(label -> labels.add(label.asText()));
        assertThat(labels).containsExactly("pending", "paid", "shipped", "cancelled");
    }

    @Test
    void stringParamCarriesModelMaxLength() {
        JsonNode email = schema("get_customer_by_email").path("properties").path("email");

        assertThat(email.path("type").asText()).isEqualTo("string");
        assertThat(email.path("maxLength").asInt()).isEqualTo(200);
    }

    @Test
    void fkToolRequiresItsForeignKey() {
        assertThat(required(schema("list_orders_by_customer_id"))).contains("customer_id");
    }

    @Test
    void hiddenSensitiveColumnNeverAppears() {
        assertThat(schema("get_product_by_id").path("properties").has("password_hash")).isFalse();

        for (ToolDef tool : PLAN.tools()) {
            assertThat(InputSchemas.build(tool, MODEL).toString())
                    .as("schema of %s", tool.name())
                    .doesNotContain("password_hash");
        }
    }

    @Test
    void everyPropertyHasADescription() {
        for (ToolDef tool : PLAN.tools()) {
            ObjectNode schema = InputSchemas.build(tool, MODEL);
            schema.path("properties").fields().forEachRemaining(entry ->
                    assertThat(entry.getValue().path("description").asText())
                            .as("description of %s.%s", tool.name(), entry.getKey())
                            .isNotBlank());
        }
    }

    @Test
    void prettyOutputIsValidMultilineJson() throws Exception {
        ObjectNode schema = schema("list_customers");
        String pretty = InputSchemas.pretty(schema);
        JsonNode parsed = MAPPER.readTree(pretty);

        assertThat(pretty).contains("\n");
        assertThat(parsed.equals(schema)).isTrue();
    }

    private static ObjectNode schema(String toolName) {
        return InputSchemas.build(tool(toolName), MODEL);
    }

    private static ToolDef tool(String name) {
        return PLAN.tools().stream()
                .filter(tool -> tool.name().equals(name))
                .findFirst()
                .orElseThrow(() -> new AssertionError("missing tool: " + name));
    }

    private static List<String> required(ObjectNode schema) {
        List<String> names = new ArrayList<>();
        schema.path("required").forEach(name -> names.add(name.asText()));
        return names;
    }
}
