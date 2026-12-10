package com.schematomcp.gui.projects;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/**
 * Unit tests for the pure formatting helpers of {@link ProjectFormat}.
 */
class ProjectFormatTest {

    @Test
    void databaseStripsCredentialsAndAppendsSchema() {
        assertThat(ProjectFormat.database(
                "jdbc:postgresql://user:secret@localhost:5432/shop?password=secret&sslmode=disable",
                "public"))
                .isEqualTo("jdbc:postgresql://localhost:5432/shop?sslmode=disable"
                        + "  \u00b7  schema public");
    }

    @Test
    void databaseFallsBackWhenUrlOrSchemaIsMissing() {
        assertThat(ProjectFormat.database(null, null))
                .isEqualTo("Unknown database  \u00b7  schema ?");
        assertThat(ProjectFormat.database("  ", "  "))
                .isEqualTo("Unknown database  \u00b7  schema ?");
    }

    @Test
    void orUnknownUsesFallbackOnlyForNullOrBlank() {
        assertThat(ProjectFormat.orUnknown(null, "fallback")).isEqualTo("fallback");
        assertThat(ProjectFormat.orUnknown("  ", "fallback")).isEqualTo("fallback");
        assertThat(ProjectFormat.orUnknown("value", "fallback")).isEqualTo("value");
    }
}
