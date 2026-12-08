package com.schematomcp.testclient;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Reads a tool's JSON input schema and turns form values into JSON-RPC arguments.
 *
 * <p>The parser preserves the order in which the schema lists its properties, which lets the GUI
 * build a form with stable field ordering. The converter applies the small MCP type set used by
 * the generated server: integer, number, boolean and string.</p>
 */
public final class InputFields {

    private InputFields() {
    }

    /**
     * One property of a tool input schema.
     *
     * @param name        property name
     * @param type        JSON schema type; defaults to {@code string} when absent
     * @param format      optional JSON schema format, or {@code null} when absent
     * @param required    whether the property appears in the schema's {@code required} array
     * @param enumValues  allowed string values; empty when the schema has no {@code enum}
     * @param description optional human-readable description, or {@code null} when absent
     */
    public record Field(String name, String type, String format, boolean required,
                        List<String> enumValues, String description) {

        /**
         * Creates an immutable field, replacing a {@code null} enum list with an empty one.
         */
        public Field {
            enumValues = enumValues == null ? List.of() : List.copyOf(enumValues);
        }
    }

    /**
     * Reads the {@code properties} of a JSON schema in declaration order.
     *
     * @param inputSchema tool {@code inputSchema} node, or {@code null}
     * @return the parsed fields; empty when the schema has no object properties
     */
    public static List<Field> parse(JsonNode inputSchema) {
        if (inputSchema == null) {
            return List.of();
        }
        JsonNode properties = inputSchema.path("properties");
        if (!properties.isObject()) {
            return List.of();
        }
        Set<String> required = new HashSet<>();
        JsonNode requiredNode = inputSchema.path("required");
        if (requiredNode.isArray()) {
            for (JsonNode item : requiredNode) {
                if (item.isTextual()) {
                    required.add(item.asText());
                }
            }
        }
        List<Field> fields = new ArrayList<>();
        var iterator = properties.fields();
        while (iterator.hasNext()) {
            Map.Entry<String, JsonNode> entry = iterator.next();
            String name = entry.getKey();
            JsonNode property = entry.getValue();
            String type = "string";
            if (property != null && property.isObject()) {
                JsonNode typeNode = property.get("type");
                if (typeNode != null && typeNode.isTextual() && !typeNode.asText().isBlank()) {
                    type = typeNode.asText();
                }
            }
            List<String> enumValues = new ArrayList<>();
            JsonNode enumNode = property == null ? null : property.get("enum");
            if (enumNode != null && enumNode.isArray()) {
                for (JsonNode value : enumNode) {
                    if (value.isTextual()) {
                        enumValues.add(value.asText());
                    } else if (!value.isNull()) {
                        enumValues.add(value.asText());
                    }
                }
            }
            fields.add(new Field(name, type, text(property, "format"),
                    required.contains(name), enumValues, text(property, "description")));
        }
        return fields;
    }

    /**
     * Converts textual form values into a JSON argument object.
     *
     * <p>Blank optional values are omitted. Blank required values are rejected. Integer values
     * are written as JSON integers, numbers as doubles, booleans as JSON booleans and every other
     * type as a string.</p>
     *
     * @param fields schema fields, usually from {@link #parse(JsonNode)}
     * @param values raw form values keyed by field name; may be {@code null}
     * @return a new JSON object with the converted arguments
     * @throws IllegalArgumentException when a required value is missing or a typed value is invalid
     */
    public static ObjectNode toArguments(List<Field> fields, Map<String, String> values)
            throws IllegalArgumentException {
        ObjectNode arguments = JsonNodeFactory.instance.objectNode();
        if (fields == null || fields.isEmpty()) {
            return arguments;
        }
        Map<String, String> source = values == null ? Map.of() : values;
        for (Field field : fields) {
            String raw = source.get(field.name());
            if (raw == null || raw.isBlank()) {
                if (field.required()) {
                    throw new IllegalArgumentException(field.name() + " is required");
                }
                continue;
            }
            String trimmed = raw.trim();
            String type = field.type() == null ? "string" : field.type();
            switch (type.toLowerCase(Locale.ROOT)) {
                case "integer" -> {
                    try {
                        arguments.put(field.name(), Long.parseLong(trimmed));
                    } catch (NumberFormatException e) {
                        throw new IllegalArgumentException(field.name() + " must be an integer");
                    }
                }
                case "number" -> {
                    try {
                        arguments.put(field.name(), Double.parseDouble(trimmed));
                    } catch (NumberFormatException e) {
                        throw new IllegalArgumentException(field.name() + " must be a number");
                    }
                }
                case "boolean" -> {
                    if ("true".equalsIgnoreCase(trimmed)) {
                        arguments.put(field.name(), true);
                    } else if ("false".equalsIgnoreCase(trimmed)) {
                        arguments.put(field.name(), false);
                    } else {
                        throw new IllegalArgumentException(field.name() + " must be a boolean");
                    }
                }
                default -> arguments.put(field.name(), raw);
            }
        }
        return arguments;
    }

    private static String text(JsonNode property, String field) {
        if (property == null || !property.isObject()) {
            return null;
        }
        JsonNode value = property.get(field);
        return value != null && value.isTextual() ? value.asText() : null;
    }
}
