package com.schematomcp.plan;

import com.schematomcp.model.ParamDef;
import com.schematomcp.model.ToolDef;
import com.schematomcp.model.ToolPlan;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Pure merge of saved tool edits into a freshly planned tool set.
 *
 * <p>Tools are matched by their identity (kind, tables and parameter names), not by name, so a
 * renamed tool keeps the edits made to it. Query structure always comes from the fresh plan:
 * only the user-editable fields (name, title, description and enabled flag) are carried over.</p>
 */
public final class PlanRestorer {

    /**
     * Result of a restore.
     *
     * @param plan          merged plan in fresh tool order, with the saved server identity when
     *                      present and the fresh identity otherwise
     * @param editsRestored number of tools whose editable fields were carried over
     * @param missing       names of saved tools that no longer exist
     * @param added         names of fresh tools that had no saved counterpart
     */
    public record Restored(ToolPlan plan, int editsRestored, List<String> missing, List<String> added) {
        public Restored {
            missing = missing == null ? List.of() : List.copyOf(missing);
            added = added == null ? List.of() : List.copyOf(added);
        }
    }

    private PlanRestorer() {
    }

    /**
     * Merges a saved plan into a fresh one.
     *
     * @param fresh freshly planned tools, used for every structural field, the warnings, and the
     *              server identity when the saved value is {@code null} or blank
     * @param saved previously saved plan, or {@code null} when nothing has been saved
     * @return the merged plan with a summary of restored, missing and added tools
     */
    public static Restored restore(ToolPlan fresh, ToolPlan saved) {
        Objects.requireNonNull(fresh, "fresh");
        if (saved == null) {
            return new Restored(fresh, 0, List.of(), List.of());
        }

        List<ToolDef> savedTools = saved.tools();
        Map<String, Integer> savedIndexByKey = new HashMap<>();
        for (int i = 0; i < savedTools.size(); i++) {
            ToolDef tool = savedTools.get(i);
            if (tool != null) {
                savedIndexByKey.putIfAbsent(key(tool), i);
            }
        }

        Set<Integer> matchedIndices = new HashSet<>();
        List<ToolDef> tools = new ArrayList<>();
        List<String> added = new ArrayList<>();
        int edits = 0;
        for (ToolDef tool : fresh.tools()) {
            if (tool == null) {
                continue;
            }
            Integer savedIndex = savedIndexByKey.get(key(tool));
            if (savedIndex == null) {
                tools.add(tool);
                added.add(tool.name());
                continue;
            }
            matchedIndices.add(savedIndex);
            ToolDef previous = savedTools.get(savedIndex);
            String description = generatedFromSameTemplate(previous.description(), tool.description())
                    ? tool.description() : previous.description();
            tools.add(new ToolDef(previous.name(), previous.title(), description,
                    tool.kind(), tool.table(), tool.relatedTable(), tool.params(), tool.outputColumns(),
                    tool.sql(), tool.returnsSingleRow(), previous.enabled()));
            if (!Objects.equals(tool.name(), previous.name())
                    || !Objects.equals(tool.title(), previous.title())
                    || !Objects.equals(tool.description(), description)
                    || tool.enabled() != previous.enabled()) {
                edits++;
            }
        }

        List<String> missing = new ArrayList<>();
        for (int i = 0; i < savedTools.size(); i++) {
            ToolDef tool = savedTools.get(i);
            if (tool != null && !matchedIndices.contains(i)) {
                missing.add(tool.name());
            }
        }

        ToolPlan plan = new ToolPlan(identity(saved.serverName(), fresh.serverName()),
                identity(saved.javaPackage(), fresh.javaPackage()), tools, fresh.warnings());
        return new Restored(plan, edits, missing, added);
    }

    /**
     * Whether a saved description is the planner's own text, differing from the fresh one only in
     * the listed columns. Such descriptions are refreshed so they never name dropped columns;
     * descriptions the user rewrote are kept.
     */
    static boolean generatedFromSameTemplate(String saved, String fresh) {
        if (saved == null || fresh == null || !saved.contains(COLUMN_LIST_PREFIX)) {
            return false;
        }
        return withoutColumnList(saved).equals(withoutColumnList(fresh));
    }

    private static final String COLUMN_LIST_PREFIX = "Returns all exposed columns: ";

    private static String withoutColumnList(String description) {
        return description.replaceAll("Returns all exposed columns: [^.]*\\.", "");
    }

    private static String identity(String saved, String fresh) {
        return saved == null || saved.isBlank() ? fresh : saved;
    }

    private static String key(ToolDef tool) {
        StringBuilder key = new StringBuilder()
                .append(String.valueOf(tool.kind())).append('|')
                .append(String.valueOf(tool.table())).append('|')
                .append(String.valueOf(tool.relatedTable())).append('|');
        List<ParamDef> params = tool.params();
        if (params != null) {
            for (int i = 0; i < params.size(); i++) {
                if (i > 0) {
                    key.append(',');
                }
                ParamDef param = params.get(i);
                key.append(param == null ? "" : String.valueOf(param.name()));
            }
        }
        return key.toString();
    }
}
