package com.schematomcp.codegen;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/**
 * Unit tests for {@link JavaNames}.
 */
class JavaNamesTest {

    @Test
    void quotesAndEscapesStringLiterals() {
        assertThat(JavaNames.javaStringLiteral("plain")).isEqualTo("\"plain\"");
        assertThat(JavaNames.javaStringLiteral("a\"b")).isEqualTo("\"a\\\"b\"");
        assertThat(JavaNames.javaStringLiteral("a\\b")).isEqualTo("\"a\\\\b\"");
        assertThat(JavaNames.javaStringLiteral("line\nnext")).isEqualTo("\"line\\nnext\"");
        assertThat(JavaNames.javaStringLiteral("tab\there")).isEqualTo("\"tab\\there\"");
        assertThat(JavaNames.javaStringLiteral("carriage\rreturn"))
                .isEqualTo("\"carriage\\rreturn\"");
        assertThat(JavaNames.javaStringLiteral("caf\u00e9")).isEqualTo("\"caf\\u00e9\"");
        assertThat(JavaNames.javaStringLiteral("bell\u0007")).isEqualTo("\"bell\\u0007\"");
    }

    @Test
    void producesValidIdentifiers() {
        assertThat(JavaNames.identifier("order_items")).isEqualTo("order_items");
        assertThat(JavaNames.identifier("hello world")).isEqualTo("hello_world");
        assertThat(JavaNames.identifier("2fast")).isEqualTo("_2fast");
        assertThat(JavaNames.identifier("class")).isEqualTo("_class");
        assertThat(JavaNames.identifier("")).isEqualTo("_");
        assertThat(JavaNames.identifier(null)).isEqualTo("_");
    }

    @Test
    void delegatesClassNamesToTheNamingStrategy() {
        assertThat(JavaNames.className("order_items")).isEqualTo("OrderItems");
        assertThat(JavaNames.className("class")).isEqualTo("_Class");
        assertThat(JavaNames.className("2fa")).isEqualTo("T2fa");
    }
}
