package com.schematomcp.gui.projects;

import com.schematomcp.core.PlanFile;

/**
 * Small formatting helpers shared by the projects home screen.
 */
final class ProjectFormat {

    private ProjectFormat() {
    }

    /**
     * Returns a credential-free description of the database and schema.
     *
     * @param jdbcUrl JDBC URL, possibly still containing credentials
     * @param schema  schema name, may be {@code null}
     * @return the sanitized URL followed by the schema name
     */
    static String database(String jdbcUrl, String schema) {
        String url = PlanFile.sanitizeJdbcUrl(jdbcUrl);
        if (url == null || url.isBlank()) {
            url = "Unknown database";
        }
        String schemaName = schema == null || schema.isBlank() ? "?" : schema;
        return url + "  ·  schema " + schemaName;
    }

    /**
     * Returns a value that can be shown in a label.
     *
     * @param value value to display
     * @param fallback text used for {@code null} or blank values
     * @return the value or the fallback
     */
    static String orUnknown(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value;
    }
}
