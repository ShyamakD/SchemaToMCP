package com.schematomcp.codegen;

import com.schematomcp.core.OutputOptions;
import com.schematomcp.model.ColumnInfo;
import com.schematomcp.model.ParamDef;
import com.schematomcp.model.SchemaModel;
import com.schematomcp.model.TableInfo;
import com.schematomcp.model.ToolDef;
import com.schematomcp.model.ToolPlan;
import com.schematomcp.plan.NamingStrategy;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

final class ToolSourceRenderer {
    private ToolSourceRenderer() {
    }

    static List<RenderedFile> render(ToolPlan plan, SchemaModel model, OutputOptions options) {
        Map<String, List<ToolDef>> byTable = new LinkedHashMap<>();
        for (ToolDef tool : plan.tools()) {
            if (tool.enabled()) {
                byTable.computeIfAbsent(tool.table(), k -> new ArrayList<>()).add(tool);
            }
        }
        List<RenderedFile> files = new ArrayList<>();
        for (Map.Entry<String, List<ToolDef>> entry : byTable.entrySet()) {
            String table = entry.getKey();
            String className = toolsClassName(table);
            files.add(new RenderedFile(toolsPath(options.javaPackage(), className + ".java"),
                    renderClass(options.javaPackage(), table, className, entry.getValue(), model)));
        }
        return files;
    }

    /**
     * Class name holding a table's tools, e.g. {@code returns -> ReturnTools}. The keyword guard of
     * {@link NamingStrategy#pascalCase(String)} is dropped because the suffix already makes the
     * name a valid, non-reserved identifier.
     */
    static String toolsClassName(String table) {
        String base = NamingStrategy.pascalCase(NamingStrategy.singularize(table));
        while (base.startsWith("_")) {
            base = base.substring(1);
        }
        return base + "Tools";
    }

    static Map<String, Object> registryModel(ToolPlan plan, OutputOptions options) {
        Map<String, List<ToolDef>> byTable = new LinkedHashMap<>();
        for (ToolDef tool : plan.tools()) {
            if (tool.enabled()) {
                byTable.computeIfAbsent(tool.table(), k -> new ArrayList<>()).add(tool);
            }
        }
        List<Map<String, Object>> classes = new ArrayList<>();
        for (String table : byTable.keySet()) {
            String className = toolsClassName(table);
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("className", className);
            item.put("varName", lowerFirst(className));
            classes.add(item);
        }
        return Map.of("javaPackage", options.javaPackage(), "toolClasses", classes);
    }

    static String instructions(ToolPlan plan) {
        List<String> tables = new ArrayList<>();
        for (ToolDef tool : plan.tools()) {
            if (tool.enabled() && !tables.contains(tool.table())) {
                tables.add(tool.table());
            }
        }
        String tableList = tables.isEmpty() ? "(no tables)" : String.join(", ", tables);
        return "Read-only PostgreSQL MCP server. Tables: " + tableList + ".";
    }

    private static String renderClass(String javaPackage, String table, String className, List<ToolDef> tools, SchemaModel model) {
        Map<String, ColumnInfo> columns = columnLookup(model, table);
        StringBuilder sb = new StringBuilder();
        sb.append("package ").append(javaPackage).append(".tools;\n\n");
        sb.append("import com.fasterxml.jackson.databind.JsonNode;\n");
        sb.append("import com.fasterxml.jackson.databind.ObjectMapper;\n");
        sb.append("import com.fasterxml.jackson.databind.node.ArrayNode;\n");
        sb.append("import com.fasterxml.jackson.databind.node.ObjectNode;\n");
        sb.append("import ").append(javaPackage).append(".core.Tool;\n");
        sb.append("import ").append(javaPackage).append(".core.ToolSupport;\n");
        sb.append("import ").append(javaPackage).append(".db.Database;\n");
        sb.append("import ").append(javaPackage).append(".protocol.JsonRpc;\n");
        sb.append("import java.sql.Connection;\n");
        sb.append("import java.sql.PreparedStatement;\n");
        sb.append("import java.sql.ResultSet;\n");
        sb.append("import java.sql.Types;\n");
        sb.append("import java.util.ArrayList;\n");
        sb.append("import java.util.List;\n\n");
        sb.append("public final class ").append(className).append(" {\n");
        sb.append("    private ").append(className).append("() {\n    }\n\n");
        sb.append("    public static List<Tool> tools(Database database, ObjectMapper mapper) {\n");
        sb.append("        List<Tool> tools = new ArrayList<>();\n");
        for (ToolDef tool : tools) {
            sb.append("        tools.add(new ").append(toolClassName(tool.name())).append("(database, mapper));\n");
        }
        sb.append("        return tools;\n    }\n");

        for (ToolDef tool : tools) {
            renderTool(sb, tool, columns);
        }
        sb.append("}\n");
        return sb.toString();
    }

    private static void renderTool(StringBuilder sb, ToolDef tool, Map<String, ColumnInfo> columns) {
        String cls = toolClassName(tool.name());
        sb.append("\n    private static final class ").append(cls).append(" implements Tool {\n");
        sb.append("        private static final String NAME = ").append(JavaNames.javaStringLiteral(tool.name())).append(";\n");
        sb.append("        private static final String SQL = ").append(JavaNames.javaStringLiteral(tool.sql())).append(";\n");
        sb.append("        private final Database database;\n");
        sb.append("        private final ObjectMapper mapper;\n\n");
        sb.append("        private ").append(cls).append("(Database database, ObjectMapper mapper) {\n");
        sb.append("            this.database = database;\n            this.mapper = mapper;\n        }\n\n");
        sb.append("        @Override\n        public String name() {\n            return NAME;\n        }\n\n");
        sb.append("        @Override\n        public ObjectNode definition() {\n");
        sb.append("            ObjectNode def = mapper.createObjectNode();\n");
        sb.append("            def.put(\"name\", NAME);\n");
        sb.append("            def.put(\"title\", ").append(JavaNames.javaStringLiteral(tool.title() == null ? tool.name() : tool.title())).append(");\n");
        sb.append("            def.put(\"description\", ").append(JavaNames.javaStringLiteral(tool.description() == null ? "" : tool.description())).append(");\n");
        sb.append("            ObjectNode schema = def.putObject(\"inputSchema\");\n");
        sb.append("            schema.put(\"type\", \"object\");\n");
        sb.append("            ObjectNode properties = schema.putObject(\"properties\");\n");
        for (ParamDef param : tool.params()) {
            ColumnInfo column = columns.get(param.column());
            renderProperty(sb, param, column);
        }
        sb.append("            ArrayNode required = schema.putArray(\"required\");\n");
        for (ParamDef param : tool.params()) {
            if (param.required()) {
                sb.append("            required.add(").append(JavaNames.javaStringLiteral(param.name())).append(");\n");
            }
        }
        sb.append("            schema.put(\"additionalProperties\", false);\n");
        sb.append("            ObjectNode annotations = def.putObject(\"annotations\");\n");
        sb.append("            annotations.put(\"readOnlyHint\", true);\n");
        sb.append("            annotations.put(\"idempotentHint\", true);\n");
        sb.append("            annotations.put(\"openWorldHint\", false);\n");
        sb.append("            return def;\n        }\n\n");

        sb.append("        @Override\n        public ObjectNode call(JsonNode args) throws Exception {\n");
        for (ParamDef param : tool.params()) {
            sb.append("            ").append(param.type().javaType()).append(" ").append(param.name())
                    .append(" = ").append(parseExpr(param)).append(";\n");
        }
        sb.append("            try (Connection connection = database.connection();\n");
        sb.append("                 PreparedStatement statement = connection.prepareStatement(SQL)) {\n");
        int index = 1;
        for (ParamDef param : tool.params()) {
            if (param.column() == null) {
                continue;
            }
            ColumnInfo column = columns.get(param.column());
            boolean isEnum = column != null && column.enumValues() != null && !column.enumValues().isEmpty();
            if (isEnum) {
                sb.append("                statement.setObject(").append(index).append(", ").append(param.name()).append(", Types.OTHER);\n");
            } else {
                sb.append("                statement.").append(setterName(param)).append("(").append(index).append(", ").append(param.name()).append(");\n");
            }
            index++;
        }
        if (tool.returnsSingleRow()) {
            sb.append("                try (ResultSet rs = statement.executeQuery()) {\n");
            sb.append("                    if (rs.next()) {\n");
            sb.append("                        ObjectNode row = ToolSupport.rowToJson(mapper, rs);\n");
            sb.append("                        ObjectNode structured = mapper.createObjectNode();\n");
            sb.append("                        structured.set(\"row\", row);\n");
            sb.append("                        return JsonRpc.toolResult(mapper, structured, mapper.writeValueAsString(structured));\n");
            sb.append("                    }\n");
            sb.append("                    return ToolSupport.notFound(mapper, ").append(notFoundMessage(tool)).append(");\n");
            sb.append("                }\n");
        } else {
            sb.append("                statement.setInt(").append(index).append(", limit + 1);\n");
            sb.append("                statement.setInt(").append(index + 1).append(", offset);\n");
            sb.append("                try (ResultSet rs = statement.executeQuery()) {\n");
            sb.append("                    ArrayNode rows = mapper.createArrayNode();\n");
            sb.append("                    int count = 0;\n");
            sb.append("                    while (rs.next()) {\n");
            sb.append("                        count++;\n");
            sb.append("                        if (count <= limit) {\n");
            sb.append("                            rows.add(ToolSupport.rowToJson(mapper, rs));\n");
            sb.append("                        }\n");
            sb.append("                    }\n");
            sb.append("                    boolean hasMore = count > limit;\n");
            sb.append("                    ObjectNode structured = mapper.createObjectNode();\n");
            sb.append("                    structured.set(\"rows\", rows);\n");
            sb.append("                    structured.put(\"count\", rows.size());\n");
            sb.append("                    structured.put(\"limit\", limit);\n");
            sb.append("                    structured.put(\"offset\", offset);\n");
            sb.append("                    structured.put(\"hasMore\", hasMore);\n");
            sb.append("                    return JsonRpc.toolResult(mapper, structured, mapper.writeValueAsString(structured));\n");
            sb.append("                }\n");
        }
        sb.append("            }\n        }\n    }\n");
    }

    private static void renderProperty(StringBuilder sb, ParamDef param, ColumnInfo column) {
        String p = param.name();
        sb.append("            ObjectNode ").append(p).append("Prop = properties.putObject(")
                .append(JavaNames.javaStringLiteral(p)).append(");\n");
        sb.append("            ").append(p).append("Prop.put(\"type\", ")
                .append(JavaNames.javaStringLiteral(param.type().jsonSchemaType())).append(");\n");
        String format = param.type().jsonFormat();
        if (format != null && !format.isBlank()) {
            sb.append("            ").append(p).append("Prop.put(\"format\", ")
                    .append(JavaNames.javaStringLiteral(format)).append(");\n");
        }
        if (column != null && column.maxLength() != null) {
            sb.append("            ").append(p).append("Prop.put(\"maxLength\", ")
                    .append(column.maxLength()).append(");\n");
        }
        if (column != null && column.enumValues() != null && !column.enumValues().isEmpty()) {
            sb.append("            ArrayNode ").append(p).append("Enum = ").append(p).append("Prop.putArray(\"enum\");\n");
            for (String value : column.enumValues()) {
                sb.append("            ").append(p).append("Enum.add(")
                        .append(JavaNames.javaStringLiteral(value)).append(");\n");
            }
        }
        if (param.minimum() != null) {
            sb.append("            ").append(p).append("Prop.put(\"minimum\", ").append(param.minimum()).append(");\n");
        }
        if (param.maximum() != null) {
            sb.append("            ").append(p).append("Prop.put(\"maximum\", ").append(param.maximum()).append(");\n");
        }
        if (param.defaultValue() != null) {
            sb.append("            ").append(p).append("Prop.put(\"default\", ").append(param.defaultValue()).append(");\n");
        }
        sb.append("            ").append(p).append("Prop.put(\"description\", ")
                .append(JavaNames.javaStringLiteral(param.description() == null ? param.name() : param.description()))
                .append(");\n");
    }

    private static String parseExpr(ParamDef param) {
        String nameLit = JavaNames.javaStringLiteral(param.name());
        if ("limit".equals(param.name())) {
            return "ToolSupport.readLimit(args)";
        }
        if ("offset".equals(param.name())) {
            return "ToolSupport.readOffset(args)";
        }
        return switch (param.type().javaType()) {
            case "Integer" -> "Integer.valueOf(ToolSupport.requireInteger(args, " + nameLit + "))";
            case "Long" -> "Long.valueOf(ToolSupport.requireLong(args, " + nameLit + "))";
            case "Double" -> "Double.valueOf(ToolSupport.requireNumber(args, " + nameLit + "))";
            case "Boolean" -> "Boolean.valueOf(ToolSupport.requireBoolean(args, " + nameLit + "))";
            case "java.math.BigDecimal" -> "ToolSupport.requireBigDecimal(args, " + nameLit + ")";
            case "java.util.UUID" -> "ToolSupport.requireUuid(args, " + nameLit + ")";
            case "java.time.LocalDate" -> "ToolSupport.requireLocalDate(args, " + nameLit + ")";
            case "java.time.LocalDateTime" -> "ToolSupport.requireLocalDateTime(args, " + nameLit + ")";
            case "java.time.OffsetDateTime" -> "ToolSupport.requireOffsetDateTime(args, " + nameLit + ")";
            default -> "ToolSupport.requireString(args, " + nameLit + ")";
        };
    }

    private static String setterName(ParamDef param) {
        return switch (param.type().javaType()) {
            case "Integer" -> "setInt";
            case "Long" -> "setLong";
            case "Double" -> "setDouble";
            case "Boolean" -> "setBoolean";
            case "java.math.BigDecimal" -> "setBigDecimal";
            case "String" -> "setString";
            default -> "setObject";
        };
    }

    private static String notFoundMessage(ToolDef tool) {
        String entity = NamingStrategy.words(NamingStrategy.singularize(tool.table()));
        StringBuilder expr = new StringBuilder("\"No ").append(escapeJavaText(entity)).append(" found\"");
        for (ParamDef param : tool.params()) {
            if (param.column() == null) {
                continue;
            }
            expr.append(" + \" with ").append(escapeJavaText(param.name())).append("=\" + ToolSupport.formatValue(")
                    .append(param.name()).append(")");
            break;
        }
        // include additional key columns
        boolean first = true;
        int seen = 0;
        StringBuilder full = new StringBuilder();
        full.append("\"No ").append(escapeJavaText(entity)).append(" found\"");
        for (ParamDef param : tool.params()) {
            if (param.column() == null) {
                continue;
            }
            if (seen == 0) {
                full.append(" + \" with ").append(escapeJavaText(param.name())).append("=\" + ToolSupport.formatValue(").append(param.name()).append(")");
            } else {
                full.append(" + \" and ").append(escapeJavaText(param.name())).append("=\" + ToolSupport.formatValue(").append(param.name()).append(")");
            }
            seen++;
        }
        if (seen == 0) {
            return full.toString();
        }
        return full.toString();
    }

    private static String escapeJavaText(String value) {
        if (value == null) {
            return "";
        }
        return value.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    private static Map<String, ColumnInfo> columnLookup(SchemaModel model, String tableName) {
        Map<String, ColumnInfo> out = new LinkedHashMap<>();
        for (TableInfo table : model.tables()) {
            if (table.name().equals(tableName)) {
                for (ColumnInfo column : table.columns()) {
                    out.put(column.name(), column);
                }
                break;
            }
        }
        return out;
    }

    private static String toolClassName(String toolName) {
        String base = NamingStrategy.pascalCase(toolName);
        if (base == null || base.isBlank()) {
            base = "Tool";
        }
        return base + "Tool";
    }

    private static Path toolsPath(String javaPackage, String fileName) {
        List<String> parts = new ArrayList<>();
        parts.add("src");
        parts.add("main");
        parts.add("java");
        if (javaPackage != null && !javaPackage.isBlank()) {
            for (String part : javaPackage.split("\\.")) {
                if (!part.isEmpty()) {
                    parts.add(part);
                }
            }
        }
        parts.add("tools");
        parts.add(fileName);
        return Path.of(parts.get(0), parts.subList(1, parts.size()).toArray(String[]::new));
    }

    private static String lowerFirst(String value) {
        if (value == null || value.isEmpty()) {
            return value;
        }
        return Character.toLowerCase(value.charAt(0)) + value.substring(1);
    }
}
