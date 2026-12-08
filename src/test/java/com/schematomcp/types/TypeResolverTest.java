package com.schematomcp.types;

import static org.assertj.core.api.Assertions.assertThat;

import com.schematomcp.model.ColumnInfo;
import com.schematomcp.model.ResolvedType;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

class TypeResolverTest {

    private static ColumnInfo column(String pgType, List<String> enumValues) {
        return new ColumnInfo("c", 1, pgType, java.sql.Types.OTHER, true, false, null, null, enumValues);
    }

    static Stream<Arguments> mappings() {
        return Stream.of(
                Arguments.of("int2", List.<String>of(), "Integer", "integer", null, "setInt", true),
                Arguments.of("int4", List.<String>of(), "Integer", "integer", null, "setInt", true),
                Arguments.of("serial", List.<String>of(), "Integer", "integer", null, "setInt", true),
                Arguments.of("int8", List.<String>of(), "Long", "integer", null, "setLong", true),
                Arguments.of("bigserial", List.<String>of(), "Long", "integer", null, "setLong", true),
                Arguments.of("numeric", List.<String>of(), "java.math.BigDecimal", "number", null, "setBigDecimal", true),
                Arguments.of("decimal", List.<String>of(), "java.math.BigDecimal", "number", null, "setBigDecimal", true),
                Arguments.of("float4", List.<String>of(), "Double", "number", null, "setDouble", true),
                Arguments.of("float8", List.<String>of(), "Double", "number", null, "setDouble", true),
                Arguments.of("bool", List.<String>of(), "Boolean", "boolean", null, "setBoolean", true),
                Arguments.of("text", List.<String>of(), "String", "string", null, "setString", true),
                Arguments.of("varchar", List.<String>of(), "String", "string", null, "setString", true),
                Arguments.of("bpchar", List.<String>of(), "String", "string", null, "setString", true),
                Arguments.of("citext", List.<String>of(), "String", "string", null, "setString", true),
                Arguments.of("uuid", List.<String>of(), "java.util.UUID", "string", "uuid", "setObject", true),
                Arguments.of("date", List.<String>of(), "java.time.LocalDate", "string", "date", "setObject", true),
                Arguments.of("timestamp", List.<String>of(), "java.time.LocalDateTime", "string", "date-time", "setObject", true),
                Arguments.of("timestamptz", List.<String>of(), "java.time.OffsetDateTime", "string", "date-time", "setObject", true),
                Arguments.of("time", List.<String>of(), "String", "string", "time", "setString", false),
                Arguments.of("timetz", List.<String>of(), "String", "string", "time", "setString", false),
                Arguments.of("order_status", List.of("pending", "paid"), "String", "string", null, "setString", true),
                Arguments.of("json", List.<String>of(), "String", "object", null, "setString", false),
                Arguments.of("jsonb", List.<String>of(), "String", "object", null, "setString", false),
                Arguments.of("_int4", List.<String>of(), "java.util.List<Integer>", "array", null, "setArray", false),
                Arguments.of("_text", List.<String>of(), "java.util.List<String>", "array", null, "setArray", false),
                Arguments.of("bytea", List.<String>of(), "byte[]", "string", null, "setBytes", false),
                Arguments.of("geometry", List.<String>of(), "String", "string", null, "setString", false)
        );
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("mappings")
    void resolvesEveryRowOfTheTypeTable(String pgType, List<String> enumValues, String javaType,
                                        String jsonSchemaType, String jsonFormat, String jdbcSetter,
                                        boolean filterable) {
        ResolvedType resolved = TypeResolver.resolve(column(pgType, enumValues));

        assertThat(resolved.javaType()).isEqualTo(javaType);
        assertThat(resolved.jsonSchemaType()).isEqualTo(jsonSchemaType);
        assertThat(resolved.jsonFormat()).isEqualTo(jsonFormat);
        assertThat(resolved.jdbcSetter()).isEqualTo(jdbcSetter);
        assertThat(resolved.filterable()).isEqualTo(filterable);
    }

    @Test
    void enumValuesTakePrecedenceOverTheUnderlyingType() {
        ResolvedType resolved = TypeResolver.resolve(column("varchar", List.of("red", "green")));

        assertThat(resolved.javaType()).isEqualTo("String");
        assertThat(resolved.jsonSchemaType()).isEqualTo("string");
        assertThat(resolved.filterable()).isTrue();
    }

    @Test
    void typeNamesAreMatchedCaseInsensitively() {
        ResolvedType resolved = TypeResolver.resolve(column("INT8", List.of()));

        assertThat(resolved.javaType()).isEqualTo("Long");
    }
}
