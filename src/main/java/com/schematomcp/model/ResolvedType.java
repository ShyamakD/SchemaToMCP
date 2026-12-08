package com.schematomcp.model;

/**
 * Java and JSON Schema representation of a PostgreSQL type.
 *
 * @param javaType       fully qualified or simple Java type used for binding and output
 * @param jsonSchemaType JSON Schema {@code type} keyword
 * @param jsonFormat     JSON Schema {@code format} keyword, or an empty string when absent
 * @param jdbcSetter     {@link java.sql.PreparedStatement} setter method used to bind the value
 * @param filterable     whether the column can safely be used in a {@code WHERE} equality filter
 */
public record ResolvedType(String javaType, String jsonSchemaType, String jsonFormat, String jdbcSetter,
                           boolean filterable) {
}
