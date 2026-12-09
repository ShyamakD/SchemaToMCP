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
 * <p>Every method yields a {@link ToolDef} or {@link ToolPlan} without modifying the supplied
 * values, returning an argument unchanged when it already has the requested state. These helpers
 * are used by the Tool Map screen and by plan validation.</p>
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
     * Returns a plan with the enabled flag set on every named tool.
     *
     * <p>Tools whose names are not in {@code toolNames} keep their current enabled flag, and the
     * original tool order is preserved. If no tool needs to change, the supplied plan is returned
     * unchanged.</p>
     *
     * @param plan      source plan
     * @param toolNames names of the tools to update; unknown names are ignored
     * @param enabled   value to assign to the enabled flag of each named tool
     * @return the original plan when nothing changes, otherwise a copy carrying the updates
     * @throws NullPointerException if {@code plan} or {@code toolNames} is {@code null}
     */
    public static ToolPlan enableMany(ToolPlan plan, Set<String> toolNames, boolean enabled) {
        Objects.requireNonNull(plan, "plan");
        Objects.requireNonNull(toolNames, "toolNames");
        List<ToolDef> tools = plan.tools();
        List<ToolDef> updated = null;
        for (int i = 0; i < tools.size(); i++) {
            ToolDef tool = tools.get(i);
            if (toolNames.contains(tool.name()) && tool.enabled() != enabled) {
                if (updated == null) {
                    updated = new ArrayList<>(tools);
                }
                updated.set(i, enable(tool, enabled));
            }
        }
        return updated == null ? plan : replaceAll(plan, updated);
    }

    /**
     * Returns a plan in which exactly the named tools are enabled.
     *
     * <p>Every tool named in {@code toolNames} is enabled and every other tool is disabled, while
     * the original tool order is preserved. If the flags already match, the supplied plan is
     * returned unchanged.</p>
     *
     * @param plan      source plan
     * @param toolNames names of the only tools that should remain enabled; unknown names are ignored
     * @return the original plan when nothing changes, otherwise a copy carrying the updates
     * @throws NullPointerException if {@code plan} or {@code toolNames} is {@code null}
     */
    public static ToolPlan enableOnly(ToolPlan plan, Set<String> toolNames) {
        Objects.requireNonNull(plan, "plan");
        Objects.requireNonNull(toolNames, "toolNames");
        List<ToolDef> tools = plan.tools();
        List<ToolDef> updated = null;
        for (int i = 0; i < tools.size(); i++) {
            ToolDef tool = tools.get(i);
            boolean shouldEnable = toolNames.contains(tool.name());
            if (tool.enabled() != shouldEnable) {
                if (updated == null) {
                    updated = new ArrayList<>(tools);
                }
                updated.set(i, enable(tool, shouldEnable));
            }
        }
        return updated == null ? plan : replaceAll(plan, updated);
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
