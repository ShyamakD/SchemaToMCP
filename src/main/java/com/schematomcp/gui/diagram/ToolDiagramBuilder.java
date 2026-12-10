package com.schematomcp.gui.diagram;

import com.schematomcp.model.ToolDef;
import com.schematomcp.model.ToolKind;
import com.schematomcp.model.ToolPlan;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

/**
 * Pure builder for the Mermaid {@code flowchart} shown on the Tool Map screen.
 *
 * <p>Only enabled tools are drawn. Each table with enabled tools becomes a subgraph containing
 * its tools, every referenced table becomes a cylinder node, and edges connect the server to its
 * tools and each tool to the table it reads. Foreign-key list tools also get a dotted edge to the
 * related parent table. The builder never touches JavaFX.</p>
 */
public final class ToolDiagramBuilder {

    private ToolDiagramBuilder() {
    }

    /**
     * Builds Mermaid {@code flowchart LR} source for the given plan.
     *
     * @param plan tool plan, or {@code null} for an empty diagram with just the server node
     * @return Mermaid source without a trailing newline
     */
    public static String build(ToolPlan plan) {
        List<String> lines = new ArrayList<>();
        lines.add("flowchart LR");
        String serverName = plan == null ? null : plan.serverName();
        lines.add("    server[\"" + label(serverName, "MCP server") + "\"]");
        if (plan == null) {
            return String.join("\n", lines);
        }

        List<ToolDef> enabled = new ArrayList<>();
        for (ToolDef tool : plan.tools()) {
            if (tool != null && tool.enabled()) {
                enabled.add(tool);
            }
        }
        if (enabled.isEmpty()) {
            return String.join("\n", lines);
        }

        Set<String> toolTables = new TreeSet<>();
        for (ToolDef tool : enabled) {
            if (tool.table() != null) {
                toolTables.add(tool.table());
            }
        }
        for (String table : toolTables) {
            lines.add("    subgraph sg_" + ErDiagramBuilder.sanitize(table) + "[\""
                    + label(table, "table") + "\"]");
            for (ToolDef tool : enabled) {
                if (table.equals(tool.table())) {
                    String name = tool.name() == null ? "" : tool.name();
                    lines.add("        " + ErDiagramBuilder.sanitize(name) + "[\""
                            + label(name, "tool") + "\"]");
                }
            }
            lines.add("    end");
        }

        Set<String> tableNodes = new TreeSet<>();
        for (ToolDef tool : enabled) {
            if (tool.table() != null) {
                tableNodes.add(tool.table());
            }
            if (tool.kind() == ToolKind.LIST_BY_FK && tool.relatedTable() != null) {
                tableNodes.add(tool.relatedTable());
            }
        }
        for (String table : tableNodes) {
            lines.add("    tbl_" + ErDiagramBuilder.sanitize(table) + "[(\""
                    + label(table, "table") + "\")]");
        }

        for (ToolDef tool : enabled) {
            String toolNode = ErDiagramBuilder.sanitize(tool.name());
            lines.add("    server --> " + toolNode);
            if (tool.table() != null) {
                lines.add("    " + toolNode + " --> tbl_"
                        + ErDiagramBuilder.sanitize(tool.table()));
            }
            if (tool.kind() == ToolKind.LIST_BY_FK && tool.relatedTable() != null) {
                lines.add("    " + toolNode + " -.-> tbl_"
                        + ErDiagramBuilder.sanitize(tool.relatedTable()));
            }
        }
        return String.join("\n", lines);
    }

    private static String label(String value, String fallback) {
        String cleaned = removeDoubleQuotes(value);
        return cleaned.isBlank() ? fallback : cleaned;
    }

    private static String removeDoubleQuotes(String value) {
        return value == null ? "" : value.replace("\"", "");
    }
}
