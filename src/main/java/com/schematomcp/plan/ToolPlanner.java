package com.schematomcp.plan;

import com.schematomcp.model.SchemaModel;
import com.schematomcp.model.TableInfo;
import com.schematomcp.model.ToolDef;
import com.schematomcp.model.ToolPlan;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * Pure, deterministic tool planner implementing section 9 of the specification.
 *
 * <p>Given an introspected {@link SchemaModel}, a user {@link Selection} and naming options,
 * this entry point produces a {@link ToolPlan} with one or more read-only tools per exposed
 * table. The planner performs no I/O and always returns the same plan for equal inputs.</p>
 */
public final class ToolPlanner {

    /**
     * Recommended upper bound on enabled tools; exceeding it only produces a warning.
     */
    static final int MAX_ENABLED_TOOLS = 60;

    private ToolPlanner() {
    }

    /**
     * Plans read-only MCP tools for every exposed table.
     *
     * <p>Tables are visited in ascending name order. Within a table the tools follow the kind
     * order {@code GET_BY_PK}, {@code GET_BY_UNIQUE}, {@code LIST}, {@code LIST_BY_FK},
     * {@code LIST_BY_COLUMN}; candidates inside a kind are ordered by column name. Tables that
     * are not exposed are skipped, and tools whose parent table is not exposed are omitted.</p>
     *
     * @param model     introspected schema
     * @param selection which tables and columns are exposed
     * @param options   server name and Java package naming options
     * @return an immutable tool plan
     * @throws NullPointerException if any argument is {@code null}
     */
    public static ToolPlan plan(SchemaModel model, Selection selection, PlannerOptions options) {
        Objects.requireNonNull(model, "model");
        Objects.requireNonNull(selection, "selection");
        Objects.requireNonNull(options, "options");

        List<ToolDef> tools = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        Set<String> takenNames = new LinkedHashSet<>();

        List<TableInfo> tables = new ArrayList<>(model.tables());
        tables.sort(Comparator.comparing(TableInfo::name));
        for (TableInfo table : tables) {
            if (!selection.isExposed(table.name())) {
                continue;
            }
            TablePlanner.planTable(model, selection, table, tools, warnings, takenNames);
        }

        if (tools.size() > MAX_ENABLED_TOOLS) {
            warnings.add("Plan contains " + tools.size() + " enabled tools; more than "
                    + MAX_ENABLED_TOOLS + " tools may be difficult for clients to use.");
        }

        return new ToolPlan(options.serverName(), options.javaPackage(), tools, warnings);
    }
}
