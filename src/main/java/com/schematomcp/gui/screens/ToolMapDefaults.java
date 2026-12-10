package com.schematomcp.gui.screens;

import com.schematomcp.gui.WizardState;
import com.schematomcp.model.SchemaModel;
import com.schematomcp.model.ToolPlan;
import com.schematomcp.plan.PlannerOptions;
import com.schematomcp.plan.Selection;
import com.schematomcp.plan.ToolPlanner;

/**
 * Default values derived from a tool plan for the Tool Map screen.
 */
final class ToolMapDefaults {

    private ToolMapDefaults() {
    }

    /**
     * Builds the naming options used when planning tools for a schema.
     *
     * <p>The default server name is the schema (or database) name followed by {@code -mcp}, and
     * the default Java package is the sanitized name followed by {@code mcp}. A reopened project
     * keeps the server name and Java package saved in its plan file when those are present.</p>
     *
     * @param state shared wizard state
     * @param model introspected schema
     * @return the planner options
     */
    static PlannerOptions optionsFor(WizardState state, SchemaModel model) {
        String serverName = null;
        String javaPackage = null;
        var saved = state.restore().get();
        if (saved != null && saved.plan() != null) {
            serverName = saved.plan().serverName();
            javaPackage = saved.plan().javaPackage();
        }
        String serverBase = deriveServerNameBase(state, model);
        if (serverName == null || serverName.isBlank()) {
            serverName = serverBase + "-mcp";
        }
        if (javaPackage == null || javaPackage.isBlank()) {
            javaPackage = sanitizePackageSegment(serverBase) + "mcp";
        }
        return new PlannerOptions(serverName, javaPackage);
    }

    /**
     * Re-plans the tools from the current model and selection, preserving server and package.
     *
     * <p>When no plan has been published yet, a fresh plan is built with the default naming
     * options so reopening a project directly on the Tool Map still shows its tools.</p>
     *
     * @param state shared wizard state
     * @param plan  current plan, used for the server name and Java package
     * @return the freshly planned tools, or the given plan when it cannot be recomputed
     */
    static ToolPlan planFor(WizardState state, ToolPlan plan) {
        SchemaModel model = state.model().get();
        if (model == null) {
            return plan;
        }
        Selection selection = state.selection().get();
        if (selection == null) {
            selection = Selection.defaults(model);
        }
        PlannerOptions options = plan == null
                ? optionsFor(state, model)
                : new PlannerOptions(plan.serverName(), plan.javaPackage());
        try {
            return ToolPlanner.plan(model, selection, options);
        } catch (RuntimeException e) {
            return plan;
        }
    }

    static String serverName(ToolPlan plan) {
        return plan == null || plan.serverName() == null || plan.serverName().isBlank()
                ? "mcp-server" : plan.serverName();
    }

    static String javaPackage(ToolPlan plan) {
        return plan == null || plan.javaPackage() == null || plan.javaPackage().isBlank()
                ? "mcpserver" : plan.javaPackage();
    }

    private static String deriveServerNameBase(WizardState state, SchemaModel model) {
        String schema = state.schema().get();
        if (schema != null && !schema.isBlank() && !"public".equalsIgnoreCase(schema)) {
            return schema;
        }
        // SPEC requires serverName derived from the database name as <db>-mcp.
        // ConnectionConfig does not expose database name; fall back to schema or "database".
        if (state.config().get() != null) {
            String cfg = state.config().get().toString();
            String db = extractDatabaseName(cfg);
            if (db != null && !db.isBlank()) {
                return db;
            }
        }
        if (schema != null && !schema.isBlank()) {
            return schema;
        }
        return "database";
    }

    private static String extractDatabaseName(String configText) {
        if (configText == null) {
            return null;
        }
        int marker = configText.indexOf("jdbc:postgresql://");
        if (marker < 0) {
            return null;
        }
        String url = configText.substring(marker);
        int quote = url.indexOf('\'');
        if (quote >= 0) {
            url = url.substring(0, quote);
        }
        int q = url.indexOf('?');
        if (q >= 0) {
            url = url.substring(0, q);
        }
        int slash = url.lastIndexOf('/');
        if (slash < 0 || slash + 1 >= url.length()) {
            return null;
        }
        return url.substring(slash + 1);
    }

    private static String sanitizePackageSegment(String value) {
        if (value == null || value.isBlank()) {
            return "db";
        }
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < value.length(); i++) {
            char c = Character.toLowerCase(value.charAt(i));
            if ((c >= 'a' && c <= 'z') || (c >= '0' && c <= '9')) {
                out.append(c);
            }
        }
        if (out.length() == 0) {
            return "db";
        }
        if (Character.isDigit(out.charAt(0))) {
            out.insert(0, 'd');
        }
        return out.toString();
    }
}
