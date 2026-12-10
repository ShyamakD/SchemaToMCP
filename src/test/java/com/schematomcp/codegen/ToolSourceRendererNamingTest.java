package com.schematomcp.codegen;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class ToolSourceRendererNamingTest {

    @Test
    void keywordTablesGetPlainClassNames() {
        assertThat(ToolSourceRenderer.toolsClassName("returns")).isEqualTo("ReturnTools");
        assertThat(ToolSourceRenderer.toolsClassName("class")).isEqualTo("ClassTools");
        assertThat(ToolSourceRenderer.toolsClassName("order_items")).isEqualTo("OrderItemTools");
    }
}
