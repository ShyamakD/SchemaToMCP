package com.schematomcp.types;

import com.schematomcp.model.ColumnInfo;
import com.schematomcp.model.ResolvedType;
import java.util.List;
import java.util.Locale;

/**
 * Maps PostgreSQL column types to Java types, JSON Schema fragments and JDBC setter methods.
 *
 * <p>The mapping is driven by {@link ColumnInfo#pgType()} and follows the table in the
 * specification. Enum columns are detected by a non-empty {@link ColumnInfo#enumValues()} list;
 * unknown types fall back to a non-filterable {@code String}.
 */
public final class TypeResolver {

    private TypeResolver() {
    }

    /**
     * Resolves the Java and JSON Schema representation of a column.
     *
     * @param c the column to resolve
     * @return the resolved mapping; never {@code null}
     * @throws IllegalArgumentException if {@code c} is {@code null}
     */
    public static ResolvedType resolve(ColumnInfo c) {
        if (c == null) {
            throw new IllegalArgumentException("column must not be null");
        }

        List<String> enumValues = c.enumValues();
        if (enumValues != null && !enumValues.isEmpty()) {
            return new ResolvedType("String", "string", null, "setString", true);
        }

        String pgType = c.pgType() == null ? "" : c.pgType().toLowerCase(Locale.ROOT);
        return switch (pgType) {
            case "int2", "int4", "serial" ->
                    new ResolvedType("Integer", "integer", null, "setInt", true);
            case "int8", "bigserial" ->
                    new ResolvedType("Long", "integer", null, "setLong", true);
            case "numeric", "decimal" ->
                    new ResolvedType("java.math.BigDecimal", "number", null, "setBigDecimal", true);
            case "float4", "float8" ->
                    new ResolvedType("Double", "number", null, "setDouble", true);
            case "bool" ->
                    new ResolvedType("Boolean", "boolean", null, "setBoolean", true);
            case "text", "varchar", "bpchar", "citext" ->
                    new ResolvedType("String", "string", null, "setString", true);
            case "uuid" ->
                    new ResolvedType("java.util.UUID", "string", "uuid", "setObject", true);
            case "date" ->
                    new ResolvedType("java.time.LocalDate", "string", "date", "setObject", true);
            case "timestamp" ->
                    new ResolvedType("java.time.LocalDateTime", "string", "date-time", "setObject", true);
            case "timestamptz" ->
                    new ResolvedType("java.time.OffsetDateTime", "string", "date-time", "setObject", true);
            case "time", "timetz" ->
                    new ResolvedType("String", "string", "time", "setString", false);
            case "json", "jsonb" ->
                    new ResolvedType("String", "object", null, "setString", false);
            case "bytea" ->
                    new ResolvedType("byte[]", "string", null, "setBytes", false);
            default -> {
                if (pgType.startsWith("_")) {
                    String elementType = elementJavaType(pgType.substring(1));
                    yield new ResolvedType("java.util.List<" + elementType + ">", "array", null, "setArray", false);
                }
                yield new ResolvedType("String", "string", null, "setString", false);
            }
        };
    }

    private static String elementJavaType(String elementPgType) {
        return switch (elementPgType) {
            case "int2", "int4", "serial" -> "Integer";
            case "int8", "bigserial" -> "Long";
            case "numeric", "decimal" -> "java.math.BigDecimal";
            case "float4", "float8" -> "Double";
            case "bool" -> "Boolean";
            case "uuid" -> "java.util.UUID";
            case "date" -> "java.time.LocalDate";
            case "timestamp" -> "java.time.LocalDateTime";
            case "timestamptz" -> "java.time.OffsetDateTime";
            default -> "String";
        };
    }
}
