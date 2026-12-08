package com.schematomcp.generated;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.schematomcp.generated.GeneratedServerHarness.RunningHttp;
import java.nio.file.Path;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * End-to-end test of the generated MCP server's tools over the HTTP transport.
 *
 * <p>It starts the generated server against the sample shop database, then exercises the
 * default tool set through JSON-RPC {@code tools/call} requests and checks the seed data
 * facts from SPEC section 16.</p>
 */
class GeneratedHttpToolsIT {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    @TempDir
    static Path tempDir;

    private static GeneratedServerHarness harness;
    private static RunningHttp http;

    @BeforeAll
    static void startServer() throws Exception {
        harness = GeneratedServerHarness.create(tempDir);
        http = harness.startHttp();
    }

    @AfterAll
    static void stopServer() throws Exception {
        if (http != null) {
            http.close();
            http = null;
        }
        if (harness != null) {
            harness.close();
            harness = null;
        }
    }

    @Test
    void getCustomerByIdReturnsTheRowWithoutPasswordHash() {
        JsonNode response = call("get_customer_by_id", args().put("id", 1));

        assertThat(isError(response)).isFalse();
        JsonNode row = row(response);
        assertThat(row.path("id").asText()).isEqualTo("1");
        assertThat(row.path("name").asText()).isEqualTo("Customer 1");
        assertThat(row.path("email").asText()).isEqualTo("customer1@example.com");
        assertThat(row.path("country").asText()).isEqualTo("US");
        assertThat(row.has("password_hash")).isFalse();
    }

    @Test
    void getCustomerByEmailFindsTheSameCustomer() {
        JsonNode response = call("get_customer_by_email",
                args().put("email", "customer1@example.com"));

        assertThat(isError(response)).isFalse();
        JsonNode row = row(response);
        assertThat(row.path("id").asText()).isEqualTo("1");
        assertThat(row.path("name").asText()).isEqualTo("Customer 1");
    }

    @Test
    void listCustomersFirstPage() {
        JsonNode data = structured(call("list_customers", args().put("limit", 5).put("offset", 0)));

        assertThat(data.path("rows").size()).isEqualTo(5);
        assertThat(data.path("count").asInt()).isEqualTo(5);
        assertThat(data.path("limit").asInt()).isEqualTo(5);
        assertThat(data.path("offset").asInt()).isZero();
        assertThat(data.path("hasMore").asBoolean()).isTrue();
    }

    @Test
    void listCustomersPastTheEndIsEmpty() {
        JsonNode data = structured(call("list_customers", args().put("limit", 100).put("offset", 24)));

        assertThat(data.path("rows").size()).isZero();
        assertThat(data.path("count").asInt()).isZero();
        assertThat(data.path("offset").asInt()).isEqualTo(24);
        assertThat(data.path("hasMore").asBoolean()).isFalse();
    }

    @Test
    void listCustomersLimitIsClampedTo100() {
        JsonNode data = structured(call("list_customers", args().put("limit", 1000)));

        assertThat(data.path("limit").asInt()).isEqualTo(100);
        assertThat(data.path("count").asInt()).isEqualTo(24);
        assertThat(data.path("hasMore").asBoolean()).isFalse();
    }

    @Test
    void listCustomersByCountryFiltersOnCountry() {
        JsonNode data = structured(call("list_customers_by_country", args().put("country", "US")));

        assertThat(data.path("count").asInt()).isEqualTo(6);
        assertThat(data.path("hasMore").asBoolean()).isFalse();
        for (JsonNode row : data.path("rows")) {
            assertThat(row.path("country").asText()).isEqualTo("US");
        }
    }

    @Test
    void listOrdersByCustomerIdReturnsOnlyThatCustomersOrders() {
        JsonNode data = structured(call("list_orders_by_customer_id",
                args().put("customer_id", 1)));

        assertThat(data.path("count").asInt()).isPositive();
        boolean sawFirstOrder = false;
        for (JsonNode row : data.path("rows")) {
            assertThat(row.path("customer_id").asText()).isEqualTo("1");
            if (row.path("id").asLong() == 1L) {
                sawFirstOrder = true;
                assertThat(row.path("amount").asText()).isEqualTo("18.37");
                assertThat(row.path("status").asText()).isEqualTo("pending");
            }
        }
        assertThat(sawFirstOrder).isTrue();
    }

    @Test
    void listOrdersByStatusReturnsOnlyPaidOrders() {
        JsonNode data = structured(call("list_orders_by_status", args().put("status", "paid")));

        assertThat(data.path("count").asInt()).isPositive();
        for (JsonNode row : data.path("rows")) {
            assertThat(row.path("status").asText()).isEqualTo("paid");
        }
    }

    @Test
    void listProductsByActiveReturnsOnlyInactiveProducts() {
        JsonNode data = structured(call("list_products_by_active", args().put("active", false)));

        assertThat(data.path("count").asInt()).isPositive();
        for (JsonNode row : data.path("rows")) {
            assertThat(row.path("active").asBoolean()).isFalse();
            assertThat(row.path("id").asLong() % 3).isZero();
        }
    }

    @Test
    void getOrderItemByCompositeKeyFindsAnExistingItem() {
        JsonNode items = structured(call("list_order_items", args().put("limit", 1))).path("rows");
        assertThat(items.size()).isEqualTo(1);
        long orderId = items.get(0).path("order_id").asLong();
        long productId = items.get(0).path("product_id").asLong();

        JsonNode response = call("get_order_item_by_order_id_and_product_id",
                args().put("order_id", orderId).put("product_id", productId));

        assertThat(isError(response)).isFalse();
        JsonNode row = row(response);
        assertThat(row.path("order_id").asLong()).isEqualTo(orderId);
        assertThat(row.path("product_id").asLong()).isEqualTo(productId);
        assertThat(row.path("quantity").asInt()).isPositive();
    }

    @Test
    void getProductByIdReturnsStringPriceAndObjectAttributes() {
        JsonNode row = row(call("get_product_by_id", args().put("id", 1)));

        assertThat(row.path("sku").asText()).isEqualTo("SKU-0001");
        assertThat(row.path("active").asBoolean()).isTrue();
        JsonNode price = row.path("price");
        assertThat(price.isTextual()).isTrue();
        assertThat(price.asText()).isEqualTo("9.99");
        JsonNode attributes = row.path("attributes");
        assertThat(attributes.isObject()).isTrue();
        assertThat(attributes.path("color").asText()).isEqualTo("red");
        assertThat(attributes.path("weight").asText()).isEqualTo("1");
    }

    @Test
    void getCustomerByIdWithUnknownIdReturnsAnError() {
        JsonNode response = call("get_customer_by_id", args().put("id", 99999));

        assertThat(isError(response)).isTrue();
        assertThat(text(response)).contains("99999");
        assertThat(hasNoRow(response)).isTrue();
    }

    @Test
    void getCustomerByEmailTreatsInjectionAsALiteral() {
        JsonNode response = call("get_customer_by_email",
                args().put("email", "x' OR '1'='1"));

        assertThat(isError(response)).isTrue();
        assertThat(text(response)).doesNotContain("customer1@example.com");
        assertThat(hasNoRow(response)).isTrue();
        assertThat(rows(response).size()).isZero();
    }

    private static JsonNode call(String tool, ObjectNode arguments) {
        JsonNode response = http.call(tool, arguments);
        assertNoLeak(response);
        return response;
    }

    private static ObjectNode args() {
        return MAPPER.createObjectNode();
    }

    private static JsonNode result(JsonNode response) {
        JsonNode result = response.path("result");
        assertThat(result.isObject()).as("JSON-RPC result in %s", response).isTrue();
        return result;
    }

    private static JsonNode structured(JsonNode response) {
        return result(response).path("structuredContent");
    }

    private static JsonNode row(JsonNode response) {
        return structured(response).path("row");
    }

    private static JsonNode rows(JsonNode response) {
        return structured(response).path("rows");
    }

    private static String text(JsonNode response) {
        return result(response).path("content").path(0).path("text").asText("");
    }

    private static boolean isError(JsonNode response) {
        return result(response).path("isError").asBoolean();
    }

    private static boolean hasNoRow(JsonNode response) {
        JsonNode row = row(response);
        return row.isMissingNode() || row.isNull();
    }

    private static void assertNoLeak(JsonNode response) {
        String text = response.path("result").path("content").path(0).path("text").asText("");
        assertThat(text)
                .doesNotContain("jdbc:postgresql")
                .doesNotContain("org.postgresql")
                .doesNotContain("Exception")
                .doesNotContain("Caused by")
                .doesNotContain("\tat ");
    }
}
