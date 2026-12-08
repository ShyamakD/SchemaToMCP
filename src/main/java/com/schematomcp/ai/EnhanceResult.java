package com.schematomcp.ai;

import com.schematomcp.model.ToolPlan;
import java.util.List;

/**
 * Result of an AI description enhancement run.
 *
 * @param plan           the input plan with only the titles and descriptions of changed tools
 *                       replaced
 * @param changes        every changed tool, in plan order
 * @param tablesSucceeded number of tables whose AI request succeeded
 * @param tablesFailed   number of tables that kept their deterministic text because the request
 *                       failed or returned unusable output
 */
public record EnhanceResult(ToolPlan plan, List<Change> changes, int tablesSucceeded,
                            int tablesFailed) {

    /**
     * Creates an immutable result, replacing a {@code null} change list with an empty one.
     */
    public EnhanceResult {
        changes = changes == null ? List.of() : List.copyOf(changes);
    }
}
