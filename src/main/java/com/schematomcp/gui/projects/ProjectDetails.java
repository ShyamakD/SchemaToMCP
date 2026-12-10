package com.schematomcp.gui.projects;

import com.schematomcp.core.PlanFile;
import com.schematomcp.core.SchemaSnapshot;
import com.schematomcp.history.HistoryEntry;
import com.schematomcp.model.SchemaModel;
import com.schematomcp.model.ToolDef;
import com.schematomcp.model.ToolPlan;
import java.io.IOException;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Reads the small amount of generated-project metadata shown by the details panel.
 */
final class ProjectDetails {

    private ProjectDetails() {
    }

    /**
     * One enabled tool shown in the details panel.
     *
     * @param name  tool name
     * @param kind  tool kind
     * @param table table the tool reads
     */
    record ToolRow(String name, String kind, String table) {
    }

    /**
     * Metadata loaded from {@code .schematomcp/plan.json} and {@code .schematomcp/schema.json}.
     *
     * @param enabledTools  enabled tools in plan order
     * @param disabledTools number of disabled tools in the plan
     * @param tableCount    number of tables in the snapshot, or {@code null} when absent
     * @param planError     message when the plan could not be read
     * @param snapshotError message when the snapshot exists but could not be read
     */
    record Details(List<ToolRow> enabledTools, int disabledTools, Integer tableCount,
                   String planError, String snapshotError) {

        Details {
            enabledTools = enabledTools == null ? List.of() : List.copyOf(enabledTools);
        }
    }

    /**
     * Loads project metadata without throwing; failures are reported in the result.
     *
     * @param entry project history entry
     * @return loaded metadata
     */
    static Details load(HistoryEntry entry) {
        List<ToolRow> enabled = new ArrayList<>();
        int disabled = 0;
        String planError = null;
        Path planPath = path(entry == null ? null : entry.planPath());
        if (planPath == null) {
            planError = "The project has no plan file path.";
        } else {
            try {
                ToolPlan plan = PlanFile.load(planPath).plan();
                if (plan != null) {
                    for (ToolDef tool : plan.tools()) {
                        if (tool == null) {
                            continue;
                        }
                        if (tool.enabled()) {
                            enabled.add(new ToolRow(ProjectFormat.orUnknown(tool.name(), "?"),
                                    tool.kind() == null ? "?" : tool.kind().name(),
                                    ProjectFormat.orUnknown(tool.table(), "?")));
                        } else {
                            disabled++;
                        }
                    }
                }
            } catch (IOException | RuntimeException e) {
                planError = "Could not read plan.json: " + messageOf(e);
            }
        }

        Integer tableCount = null;
        String snapshotError = null;
        Path projectDir = path(entry == null ? null : entry.outputDir());
        if (projectDir != null) {
            try {
                Optional<SchemaModel> snapshot = SchemaSnapshot.loadIfPresent(projectDir);
                if (snapshot.isPresent()) {
                    List<?> tables = snapshot.get().tables();
                    tableCount = tables == null ? 0 : tables.size();
                }
            } catch (IOException | RuntimeException e) {
                snapshotError = "Could not read schema.json: " + messageOf(e);
            }
        }
        return new Details(enabled, disabled, tableCount, planError, snapshotError);
    }

    private static Path path(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return Path.of(value);
        } catch (InvalidPathException e) {
            return null;
        }
    }

    private static String messageOf(Throwable error) {
        Throwable current = error;
        while (current.getCause() != null && current.getCause() != current) {
            current = current.getCause();
        }
        String message = current.getMessage();
        return message == null || message.isBlank() ? current.getClass().getSimpleName() : message;
    }
}
