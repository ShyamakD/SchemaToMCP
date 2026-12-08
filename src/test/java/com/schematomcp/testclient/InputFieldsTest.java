package com.schematomcp.testclient;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class InputFieldsTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Test
    void parseReadsPropertiesInOrderWithTypesAndMetadata() throws Exception {
        JsonNode schema = MAPPER.readTree("""
                {
                  "type": "object",
                  "properties": {
                    "id": {"type": "integer", "description": "Customer id"},
                    "status": {"type": "string", "enum": ["pending", "paid"], "description": "Order status"},
                    "nickname": {"description": "Display name"},
                    "score": {"type": "number", "format": "double"},
                    "active": {"type": "boolean"}
                  },
                  "required": ["id", "status"]
                }
                """);

        List<InputFields.Field> fields = InputFields.parse(schema);

        assertThat(fields).extracting(InputFields.Field::name)
                .containsExactly("id", "status", "nickname", "score", "active");
        assertThat(fields).extracting(InputFields.Field::type)
                .containsExactly("integer", "string", "string", "number", "boolean");
        assertThat(fields).extracting(InputFields.Field::required)
                .containsExactly(true, true, false, false, false);

        assertThat(fields.get(0).description()).isEqualTo("Customer id");
        assertThat(fields.get(0).format()).isNull();
        assertThat(fields.get(1).enumValues()).containsExactly("pending", "paid");
        assertThat(fields.get(1).description()).isEqualTo("Order status");
        assertThat(fields.get(2).type()).isEqualTo("string");
        assertThat(fields.get(2).description()).isEqualTo("Display name");
        assertThat(fields.get(3).format()).isEqualTo("double");
        assertThat(fields.get(4).format()).isNull();
        assertThat(fields.get(4).description()).isNull();
    }

    @Test
    void toArgumentsConvertsValuesByFieldType() {
        List<InputFields.Field> fields = List.of(
                field("id", "integer", true),
                field("price", "number", true),
                field("active", "boolean", true),
                field("name", "string", true));

        ObjectNode arguments = InputFields.toArguments(fields,
                Map.of("id", "42", "price", "12.5", "active", "false", "name", "Ada"));

        assertThat(arguments.get("id").isIntegralNumber()).isTrue();
        assertThat(arguments.get("id").asLong()).isEqualTo(42L);
        assertThat(arguments.get("price").isFloatingPointNumber()).isTrue();
        assertThat(arguments.get("price").asDouble()).isEqualTo(12.5);
        assertThat(arguments.get("active").isBoolean()).isTrue();
        assertThat(arguments.get("active").asBoolean()).isFalse();
        assertThat(arguments.get("name").isTextual()).isTrue();
        assertThat(arguments.get("name").asText()).isEqualTo("Ada");
    }

    @Test
    void booleanArgumentsAcceptBothTrueAndFalse() {
        List<InputFields.Field> fields = List.of(
                field("enabled", "boolean", true),
                field("archived", "boolean", true));

        ObjectNode arguments = InputFields.toArguments(fields,
                Map.of("enabled", "true", "archived", "false"));

        assertThat(arguments.get("enabled").booleanValue()).isTrue();
        assertThat(arguments.get("archived").booleanValue()).isFalse();
    }

    @Test
    void blankOptionalValuesAreOmitted() {
        List<InputFields.Field> fields = List.of(
                field("limit", "integer", false),
                field("note", "string", false));

        ObjectNode arguments = InputFields.toArguments(fields, Map.of("limit", " ", "note", ""));

        assertThat(arguments.isEmpty()).isTrue();
    }

    @Test
    void blankRequiredValueIsRejectedWithTheFieldName() {
        List<InputFields.Field> fields = List.of(field("id", "integer", true));

        assertThatThrownBy(() -> InputFields.toArguments(fields, Map.of("id", " ")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("id");
    }

    @Test
    void badIntegerTextIsRejected() {
        List<InputFields.Field> fields = List.of(field("id", "integer", true));

        assertThatThrownBy(() -> InputFields.toArguments(fields, Map.of("id", "not-a-number")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("must be an integer");
    }

    @Test
    void badBooleanTextIsRejected() {
        List<InputFields.Field> fields = List.of(field("active", "boolean", true));

        assertThatThrownBy(() -> InputFields.toArguments(fields, Map.of("active", "yes")))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private static InputFields.Field field(String name, String type, boolean required) {
        return new InputFields.Field(name, type, null, required, List.of(), null);
    }
}
