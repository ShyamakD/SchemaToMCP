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
     * Re-plans the tools from the current model and selection, preserving server and package.
     *
     * @param state shared wizard state
     * @param plan  current plan, used for the server name and Java package
     * @return the freshly planned tools, or the given plan when it cannot be recomputed
     */
    static ToolPlan planFor(WizardState state, ToolPlan plan) {
        if (plan == null) {
            return null;
        }
        SchemaModel model = state.model().get();
        if (model == null) {
            return plan;
        }
        Selection selection = state.selection().get();
        if (selection == null) {
            selection = Selection.defaults(model);
        }
        try {
            return ToolPlanner.plan(model, selection,
                    new PlannerOptions(plan.serverName(), plan.javaPackage()));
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
}
