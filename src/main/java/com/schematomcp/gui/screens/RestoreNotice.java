package com.schematomcp.gui.screens;

import com.schematomcp.core.PlanFile;
import com.schematomcp.gui.WizardState;
import com.schematomcp.model.ToolPlan;
import com.schematomcp.plan.PlanRestorer;
import java.util.ArrayList;
import java.util.List;

/**
 * Merges a reopened plan into a freshly planned tool set and summarizes the differences.
 */
final class RestoreNotice {

    private RestoreNotice() {
    }

    /**
     * Applies the pending restore, if any, to the fresh plan and publishes the result.
     *
     * <p>The saved edits are matched by tool key so renamed tools survive a rename without
     * changing their query. The pending restore is cleared once it has been applied so a later
     * visit does not overwrite new edits.</p>
     *
     * @param state shared wizard state
     * @param fresh freshly planned tools
     * @return the merged plan, or {@code fresh} when nothing is pending
     */
    static ToolPlan applyRestore(WizardState state, ToolPlan fresh) {
        PlanFile saved = state.restore().get();
        if (saved == null || saved.plan() == null || fresh == null) {
            return fresh;
        }
        var restored = PlanRestorer.restore(fresh, saved.plan());
        ToolPlan merged = restored.plan();
        state.plan().set(merged);
        state.notice().set(summary(restored.editsRestored(), restored.missing(), restored.added()));
        state.restore().set(null);
        return merged;
    }

    /**
     * Builds a one-line description of what was restored.
     *
     * @param edits  number of tools whose name, title, description or enabled flag changed
     * @param missing names of saved tools that no longer exist
     * @param added   names of freshly planned tools that were not saved
     * @return the summary, or {@code null} when there is nothing to report
     */
    static String summary(int edits, List<String> missing, List<String> added) {
        List<String> parts = new ArrayList<>();
        if (edits > 0) {
            parts.add("Restored " + edits + (edits == 1 ? " edit" : " edits"));
        }
        if (missing != null && !missing.isEmpty()) {
            int count = missing.size();
            parts.add(count + (count == 1 ? " tool no longer exists (" : " tools no longer exist (")
                    + String.join(", ", missing) + ")");
        }
        if (added != null && !added.isEmpty()) {
            int count = added.size();
            parts.add(count + (count == 1 ? " new tool" : " new tools"));
        }
        return parts.isEmpty() ? null : String.join("; ", parts);
    }
}
