package com.schematomcp.plan;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

class QueryBuilderTest {

    @Test
    void quotesSimpleIdentifiers() {
        assertThat(QueryBuilder.quoteIdent("id")).isEqualTo("\"id\"");
        assertThat(QueryBuilder.qualified("public", "orders")).isEqualTo("\"public\".\"orders\"");
    }

    @Test
    void doublesEmbeddedDoubleQuotes() {
        assertThat(QueryBuilder.quoteIdent("we\"ird")).isEqualTo("\"we\"\"ird\"");
        assertThat(QueryBuilder.quoteIdent("a\"b\"c")).isEqualTo("\"a\"\"b\"\"c\"");
    }

    @Test
    void quotesReservedWordsAsPlainIdentifiers() {
        assertThat(QueryBuilder.quoteIdent("order")).isEqualTo("\"order\"");
        assertThat(QueryBuilder.quoteIdent("user")).isEqualTo("\"user\"");
        assertThat(QueryBuilder.select("public", "order", List.of("user"),
                List.of(), List.of(), false))
                .isEqualTo("SELECT \"user\"\nFROM \"public\".\"order\"");
    }

    @Test
    void buildsFullPagedSelect() {
        String sql = QueryBuilder.select("public", "orders",
                List.of("id", "customer_id", "amount", "status"),
                List.of("customer_id"), List.of("id"), true);

        assertThat(sql).isEqualTo(
                "SELECT \"id\", \"customer_id\", \"amount\", \"status\"\n"
                        + "FROM \"public\".\"orders\"\n"
                        + "WHERE \"customer_id\" = ?\n"
                        + "ORDER BY \"id\"\n"
                        + "LIMIT ? OFFSET ?");
    }

    @Test
    void buildsSelectWithoutWhereOrderOrPaging() {
        String sql = QueryBuilder.select("public", "customers", List.of("id", "name"),
                List.of(), List.of(), false);

        assertThat(sql).isEqualTo("SELECT \"id\", \"name\"\nFROM \"public\".\"customers\"");
    }

    @Test
    void buildsMultiplePredicatesAndOrderColumns() {
        String sql = QueryBuilder.select("shop", "order_items", List.of("order_id", "product_id", "quantity"),
                List.of("order_id", "product_id"), List.of("order_id", "product_id"), true);

        assertThat(sql).isEqualTo(
                "SELECT \"order_id\", \"product_id\", \"quantity\"\n"
                        + "FROM \"shop\".\"order_items\"\n"
                        + "WHERE \"order_id\" = ? AND \"product_id\" = ?\n"
                        + "ORDER BY \"order_id\", \"product_id\"\n"
                        + "LIMIT ? OFFSET ?");
    }
}
