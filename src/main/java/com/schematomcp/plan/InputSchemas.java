package com.schematomcp.plan;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.schematomcp.model.ColumnInfo;
import com.schematomcp.model.ParamDef;
import com.schematomcp.model.ResolvedType;
import com.schematomcp.model.SchemaModel;
import com.schematomcp.model.TableInfo;
import com.schematomcp.model.ToolDef;
import java.util.Objects;

/**
 * Pure builder for the MCP {@code inputSchema} of a planned tool.
 *
 * <p>The generated schema is a strict JSON Schema object: one property per tool parameter,
 * required parameters listed explicitly, and {@code additionalProperties} set to {@code false}.
 * Column-specific details such as maximum length and enum labels are read from the introspected
 * {@link SchemaModel}.</p>
 */
public final class InputSchemas {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private InputSchemas() {
    }

    /**
     * Builds the input schema for one tool.
     *
     * @param tool  tool whose parameters are described
     * @param model introspected schema used for column metadata, or {@code null} when unavailable
     * @return a fresh object node describing the tool input
     * @throws NullPointerException if {@code tool} is {@code null}
     */
    public static ObjectNode build(ToolDef tool, SchemaModel model) {
        Objects.requireNonNull(tool, "tool");
        ObjectNode schema = MAPPER.createObjectNode();
        schema.put("type", "object");
        ObjectNode properties = schema.putObject("properties");
        ArrayNode required = MAPPER.createArrayNode();

        TableInfo table = findTable(model, tool.table());
        for (ParamDef param : tool.params()) {
            if (param == null) {
                continue;
            }
            ObjectNode property = properties.putObject(param.name());
            ResolvedType type = param.type();
            String jsonType = type == null || type.jsonSchemaType() == null
                    ? "string" : type.jsonSchemaType();
            property.put("type", jsonType);
            if (type != null && type.jsonFormat() != null) {
                property.put("format", type.jsonFormat());
            }

            ColumnInfo column = findColumn(table, param.column());
            if (column != null) {
                if ("string".equals(jsonType) && column.maxLength() != null) {
                    property.put("maxLength", column.maxLength().intValue());
                }
                if (!column.enumValues().isEmpty()) {
                    ArrayNode labels = property.putArray("enum");
                    for (String label : column.enumValues()) {
                        labels.add(label);
                    }
                }
            }

            if (param.minimum() != null) {
                property.put("minimum", param.minimum().intValue());
            }
            if (param.maximum() != null) {
                property.put("maximum", param.maximum().intValue());
            }
            if (param.defaultValue() != null) {
                property.put("default", param.defaultValue().intValue());
            }
            String description = param.description();
            property.put("description", description == null ? "" : description);

            if (param.required()) {
                required.add(param.name());
            }
        }

        schema.set("required", required);
        schema.put("additionalProperties", false);
        return schema;
    }

    /**
     * Renders a schema as indented JSON.
     *
     * @param schema schema to render
     * @return pretty-printed JSON, or an empty string when {@code schema} is {@code null}
     */
    public static String pretty(ObjectNode schema) {
        return schema == null ? "" : schema.toPrettyString();
    }

    private static TableInfo findTable(SchemaModel model, String tableName) {
        if (model == null || tableName == null) {
            return null;
        }
        for (TableInfo table : model.tables()) {
            if (tableName.equals(table.name())) {
                return table;
            }
        }
        return null;
    }

    private static ColumnInfo findColumn(TableInfo table, String columnName) {
        if (table == null || columnName == null) {
            return null;
        }
        for (ColumnInfo column : table.columns()) {
            if (columnName.equals(column.name())) {
                return column;
            }
        }
        return null;
    }
}
