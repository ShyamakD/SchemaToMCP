package com.schematomcp.plan;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.LinkedHashSet;
import java.util.Set;
import org.junit.jupiter.api.Test;

class NamingStrategyTest {

    @Test
    void singularizesCommonPlurals() {
        assertThat(NamingStrategy.singularize("customers")).isEqualTo("customer");
        assertThat(NamingStrategy.singularize("categories")).isEqualTo("category");
        assertThat(NamingStrategy.singularize("order_items")).isEqualTo("order_item");
        assertThat(NamingStrategy.singularize("addresses")).isEqualTo("address");
        assertThat(NamingStrategy.singularize("status")).isEqualTo("status");
        assertThat(NamingStrategy.singularize("class")).isEqualTo("class");
        assertThat(NamingStrategy.singularize("analysis")).isEqualTo("analysis");
        assertThat(NamingStrategy.singularize("boxes")).isEqualTo("box");
        assertThat(NamingStrategy.singularize("branches")).isEqualTo("branch");
        assertThat(NamingStrategy.singularize("dishes")).isEqualTo("dish");
        assertThat(NamingStrategy.singularize("cars")).isEqualTo("car");
        assertThat(NamingStrategy.singularize("business")).isEqualTo("business");
    }

    @Test
    void singularizeLeavesShortAndEmptyInputsAlone() {
        assertThat(NamingStrategy.singularize("")).isEmpty();
        assertThat(NamingStrategy.singularize(null)).isNull();
    }

    @Test
    void listNameUsesTableWhenItEndsInS() {
        assertThat(NamingStrategy.listName("customers")).isEqualTo("customers");
        assertThat(NamingStrategy.listName("order_items")).isEqualTo("order_items");
        assertThat(NamingStrategy.listName("status")).isEqualTo("status");
        assertThat(NamingStrategy.listName("customer")).isEqualTo("customers");
        assertThat(NamingStrategy.listName("order_item")).isEqualTo("order_items");
        assertThat(NamingStrategy.listName(null)).isNull();
    }

    @Test
    void wordsSplitsUnderscores() {
        assertThat(NamingStrategy.words("order_item")).isEqualTo("order item");
        assertThat(NamingStrategy.words("customer")).isEqualTo("customer");
        assertThat(NamingStrategy.words(null)).isNull();
    }

    @Test
    void toToolNameNormalizesCharacters() {
        assertThat(NamingStrategy.toToolName("Get Customer By Id")).isEqualTo("get_customer_by_id");
        assertThat(NamingStrategy.toToolName("foo--bar")).isEqualTo("foo_bar");
        assertThat(NamingStrategy.toToolName("Vendor:Name")).isEqualTo("vendor_name");
        assertThat(NamingStrategy.toToolName("123abc")).isEqualTo("t_123abc");
        assertThat(NamingStrategy.toToolName("list_orders")).isEqualTo("list_orders");
    }

    @Test
    void toToolNameTruncatesToExactlySixtyFourCharacters() {
        String raw = "a".repeat(100);
        String name = NamingStrategy.toToolName(raw);

        assertThat(name).hasSize(64);
        assertThat(name).startsWith("a".repeat(59) + "_");
        assertThat(name).matches("^[a-z][a-z0-9_]{0,63}$");
        assertThat(NamingStrategy.isValidToolName(name)).isTrue();
    }

    @Test
    void isValidToolNameEnforcesGrammar() {
        assertThat(NamingStrategy.isValidToolName("get_customer_by_id")).isTrue();
        assertThat(NamingStrategy.isValidToolName("t_123")).isTrue();
        assertThat(NamingStrategy.isValidToolName("Get")).isFalse();
        assertThat(NamingStrategy.isValidToolName("1abc")).isFalse();
        assertThat(NamingStrategy.isValidToolName("with-dash")).isFalse();
        assertThat(NamingStrategy.isValidToolName("a".repeat(65))).isFalse();
        assertThat(NamingStrategy.isValidToolName(null)).isFalse();
    }

    @Test
    void uniqueNameAppendsFirstFreeSuffixWithoutMutatingTheSet() {
        Set<String> taken = new LinkedHashSet<>(Set.of("list_orders", "list_orders_2"));

        assertThat(NamingStrategy.uniqueName("list_orders", taken)).isEqualTo("list_orders_3");
        assertThat(NamingStrategy.uniqueName("fresh_name", taken)).isEqualTo("fresh_name");
        assertThat(NamingStrategy.uniqueName("other", Set.of())).isEqualTo("other");
        assertThat(taken).containsExactlyInAnyOrder("list_orders", "list_orders_2");
    }

    @Test
    void pascalCaseConvertsSnakeCase() {
        assertThat(NamingStrategy.pascalCase("order_item")).isEqualTo("OrderItem");
        assertThat(NamingStrategy.pascalCase("customers")).isEqualTo("Customers");
        assertThat(NamingStrategy.pascalCase("a_b_c")).isEqualTo("ABC");
    }

    @Test
    void pascalCaseHandlesReservedWordsAndLeadingDigits() {
        assertThat(NamingStrategy.pascalCase("class")).isEqualTo("_Class");
        assertThat(NamingStrategy.pascalCase("int")).isEqualTo("_Int");
        assertThat(NamingStrategy.pascalCase("new")).isEqualTo("_New");
        assertThat(NamingStrategy.pascalCase("1st_place")).isEqualTo("T1stPlace");
        assertThat(NamingStrategy.pascalCase("")).isEmpty();
        assertThat(NamingStrategy.pascalCase(null)).isNull();
    }
}
