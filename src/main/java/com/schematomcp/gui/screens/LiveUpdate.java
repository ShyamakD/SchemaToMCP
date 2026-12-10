package com.schematomcp.gui.screens;

import com.schematomcp.core.SchemaSnapshot;
import com.schematomcp.drift.DriftItem;
import com.schematomcp.drift.DriftReport;
import com.schematomcp.drift.SchemaDiff;
import com.schematomcp.gui.WizardState;
import com.schematomcp.model.SchemaModel;
import com.schematomcp.model.ToolPlan;
import com.schematomcp.plan.PlanRestorer;
import com.schematomcp.plan.PlannerOptions;
import com.schematomcp.plan.Selection;
import com.schematomcp.plan.ToolPlanner;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Applies a live schema change to the shared wizard state.
 *
 * <p>This is the JavaFX-side half of live monitoring: it adapts the current selection, plans the
 * new tools, merges the user's edits back in, records the drift and publishes everything through
 * {@link WizardState}. It must be called on the JavaFX application thread.</p>
 */
public final class LiveUpdate {

    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm:ss");
    private static final int MAX_SUMMARY_ITEMS = 4;

    /**
     * Result of applying one live schema change.
     *
     * @param model   the freshly introspected schema now stored in the wizard state
     * @param selection the adapted selection matching {@code model}
     * @param plan    the re-planned tool set with the user's edits merged back in
     * @param report  drift between the old and the new schema
     * @param notice  the "Database changed at ..." notice without any regeneration suffix
     */
    public record Outcome(SchemaModel model, Selection selection, ToolPlan plan,
                          DriftReport report, String notice) {
    }

    private LiveUpdate() {
    }

    /**
     * Adapts the selection and plan in {@code state} to a newly introspected schema.
     *
     * <p>Existing table and column choices are kept, removed objects are dropped, new tables are
     * exposed with sensitive-looking columns hidden, and tools are re-planned with the user's
     * names, descriptions and enabled flags restored. The model, selection, plan, drift, notice
     * and live revision are written to {@code state}.</p>
     *
     * @param state    shared wizard state; must currently hold {@code oldModel}
     * @param oldModel schema the current selection and plan were built from
     * @param liveModel freshly introspected live schema
     * @return what was applied
     * @throws NullPointerException if an argument is {@code null}
     */
    public static Outcome apply(WizardState state, SchemaModel oldModel, SchemaModel liveModel) {
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(oldModel, "oldModel");
        Objects.requireNonNull(liveModel, "liveModel");

        Selection current = state.selection().get();
        Selection adapted = RestoreSelection.adapted(current, oldModel, liveModel);
        if (adapted == null) {
            adapted = Selection.defaults(liveModel);
        }

        ToolPlan currentPlan = state.plan().get();
        ToolPlan driftPlan = currentPlan == null
                ? new ToolPlan(null, null, List.of(), List.of()) : currentPlan;
        DriftReport report = SchemaDiff.compare(
                SchemaSnapshot.withoutHidden(oldModel, current),
                SchemaSnapshot.withoutHidden(liveModel, current),
                driftPlan);

        PlannerOptions options = currentPlan == null
                ? ToolMapDefaults.optionsFor(state, liveModel)
                : new PlannerOptions(currentPlan.serverName(), currentPlan.javaPackage());
        ToolPlan fresh = ToolPlanner.plan(liveModel, adapted, options);
        ToolPlan merged = PlanRestorer.restore(fresh, currentPlan).plan();

        String notice = "Database changed at " + LocalTime.now().format(TIME) + ": "
                + summarize(report);

        state.model().set(liveModel);
        state.selection().set(adapted);
        state.plan().set(merged);
        state.drift().set(report);
        state.notice().set(notice);
        state.liveRevision().set(state.liveRevision().get() + 1);
        return new Outcome(liveModel, adapted, merged, report, notice);
    }

    private static String summarize(DriftReport report) {
        List<String> parts = new ArrayList<>();
        for (DriftItem item : report.items()) {
            parts.add(describe(item));
        }
        if (parts.isEmpty()) {
            parts.add("schema changed");
        }
        if (parts.size() > MAX_SUMMARY_ITEMS) {
            int more = parts.size() - MAX_SUMMARY_ITEMS;
            List<String> shortened = new ArrayList<>(parts.subList(0, MAX_SUMMARY_ITEMS));
            shortened.add("and " + more + " more");
            return String.join(", ", shortened);
        }
        return String.join(", ", parts);
    }

    private static String describe(DriftItem item) {
        String label = item.table() == null ? "schema" : item.table();
        if (item.column() != null && !item.column().isBlank()) {
            label = label + "." + item.column();
        }
        String message = item.message() == null ? "" : item.message();
        if ("table removed".equals(message) || "column removed".equals(message)) {
            return label + " removed";
        }
        if ("new table".equals(message) || message.startsWith("new column")) {
            return label + " added";
        }
        return label + " changed";
    }
}
