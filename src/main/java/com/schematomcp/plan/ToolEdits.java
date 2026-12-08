package com.schematomcp.plan;

import com.schematomcp.model.ToolDef;
import com.schematomcp.model.ToolPlan;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Pure helpers for editing a {@link ToolPlan} without mutating the immutable records.
 *
 * <p>Every method returns a new {@link ToolDef} or {@link ToolPlan}; the supplied values are never
 * modified. These helpers are used by the Tool Map screen and by plan validation.</p>
 */
public final class ToolEdits {

    private ToolEdits() {
    }

    /**
     * Returns a copy of the tool with a new name.
     *
     * @param tool    source tool
     * @param newName replacement name
     * @return a copy carrying the new name
     * @throws NullPointerException if {@code tool} is {@code null}
     */
    public static ToolDef rename(ToolDef tool, String newName) {
        Objects.requireNonNull(tool, "tool");
        return new ToolDef(newName, tool.title(), tool.description(), tool.kind(), tool.table(),
                tool.relatedTable(), tool.params(), tool.outputColumns(), tool.sql(),
                tool.returnsSingleRow(), tool.enabled());
    }

    /**
     * Returns a copy of the tool with a new title and description.
     *
     * @param tool        source tool
     * @param title       replacement title
     * @param description replacement description
     * @return a copy carrying the new title and description
     * @throws NullPointerException if {@code tool} is {@code null}
     */
    public static ToolDef describe(ToolDef tool, String title, String description) {
        Objects.requireNonNull(tool, "tool");
        return new ToolDef(tool.name(), title, description, tool.kind(), tool.table(),
                tool.relatedTable(), tool.params(), tool.outputColumns(), tool.sql(),
                tool.returnsSingleRow(), tool.enabled());
    }

    /**
     * Returns a copy of the tool with a new enabled flag.
     *
     * @param tool    source tool
     * @param enabled whether the tool should be exposed
     * @return a copy carrying the new enabled flag
     * @throws NullPointerException if {@code tool} is {@code null}
     */
    public static ToolDef enable(ToolDef tool, boolean enabled) {
        Objects.requireNonNull(tool, "tool");
        return new ToolDef(tool.name(), tool.title(), tool.description(), tool.kind(), tool.table(),
                tool.relatedTable(), tool.params(), tool.outputColumns(), tool.sql(),
                tool.returnsSingleRow(), enabled);
    }

    /**
     * Validates a candidate tool name against the naming grammar and the other tools.
     *
     * <p>The tool at {@code indexOfEditedTool} is ignored during the uniqueness check so a tool may
     * keep its current name. Duplicate detection compares exact strings.</p>
     *
     * @param candidate         proposed name
     * @param allTools          every tool in the plan, or {@code null} for no uniqueness check
     * @param indexOfEditedTool index of the tool being renamed, or a negative value when unknown
     * @return an empty optional when the name is valid, otherwise a human-readable message
     */
    public static Optional<String> nameError(String candidate, List<ToolDef> allTools,
                                             int indexOfEditedTool) {
        if (!NamingStrategy.isValidToolName(candidate)) {
            return Optional.of("Tool names must match ^[a-z][a-z0-9_]{0,63}$.");
        }
        if (allTools == null) {
            return Optional.empty();
        }
        for (int i = 0; i < allTools.size(); i++) {
            if (i == indexOfEditedTool) {
                continue;
            }
            ToolDef other = allTools.get(i);
            if (other != null && Objects.equals(candidate, other.name())) {
                return Optional.of("Another tool is already named '" + candidate + "'.");
            }
        }
        return Optional.empty();
    }

    /**
     * Returns every problem that prevents the plan from being generated.
     *
     * <p>One message is added for each invalid tool name and for each duplicate name after its
     * first occurrence. A final message is added when no tool is enabled. The result is empty when
     * the plan is ready to generate.</p>
     *
     * @param plan plan to validate
     * @return an immutable list of error messages, empty when the plan is valid
     * @throws NullPointerException if {@code plan} is {@code null}
     */
    public static List<String> planErrors(ToolPlan plan) {
        Objects.requireNonNull(plan, "plan");
        List<String> errors = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (ToolDef tool : plan.tools()) {
            String name = tool.name();
            if (!NamingStrategy.isValidToolName(name)) {
                errors.add("Tool name '" + String.valueOf(name)
                        + "' is invalid; names must match ^[a-z][a-z0-9_]{0,63}$.");
            } else if (!seen.add(name)) {
                errors.add("Duplicate tool name '" + name + "'.");
            }
        }
        if (enabledCount(plan) == 0) {
            errors.add("At least one tool must be enabled.");
        }
        return List.copyOf(errors);
    }

    /**
     * Returns a copy of the plan with one tool replaced.
     *
     * @param plan    source plan
     * @param index   index of the tool to replace
     * @param updated replacement tool
     * @return a copy carrying the replacement
     * @throws NullPointerException      if {@code plan} or {@code updated} is {@code null}
     * @throws IndexOutOfBoundsException if {@code index} is outside the tool list
     */
    public static ToolPlan replace(ToolPlan plan, int index, ToolDef updated) {
        Objects.requireNonNull(plan, "plan");
        Objects.requireNonNull(updated, "updated");
        List<ToolDef> tools = new ArrayList<>(plan.tools());
        tools.set(index, updated);
        return new ToolPlan(plan.serverName(), plan.javaPackage(), tools, plan.warnings());
    }

    /**
     * Returns a copy of the plan with every tool replaced.
     *
     * @param plan  source plan
     * @param tools replacement tools
     * @return a copy carrying the replacement tools
     * @throws NullPointerException if {@code plan} is {@code null}
     */
    public static ToolPlan replaceAll(ToolPlan plan, List<ToolDef> tools) {
        Objects.requireNonNull(plan, "plan");
        return new ToolPlan(plan.serverName(), plan.javaPackage(), tools, plan.warnings());
    }

    /**
     * Counts the enabled tools in a plan.
     *
     * @param plan plan to inspect
     * @return the number of enabled tools
     * @throws NullPointerException if {@code plan} is {@code null}
     */
    public static int enabledCount(ToolPlan plan) {
        Objects.requireNonNull(plan, "plan");
        int count = 0;
        for (ToolDef tool : plan.tools()) {
            if (tool.enabled()) {
                count++;
            }
        }
        return count;
    }
}
