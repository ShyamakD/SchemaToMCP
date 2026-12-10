package com.schematomcp.gui.screens;

import com.schematomcp.core.PlanFile;
import com.schematomcp.core.SchemaSnapshot;
import com.schematomcp.drift.DriftReport;
import com.schematomcp.drift.SchemaDiff;
import com.schematomcp.model.SchemaModel;
import java.io.IOException;
import java.nio.file.Path;
import java.util.Optional;

/**
 * Computes schema drift for a reopened project.
 *
 * <p>The generated project may contain a schema snapshot under {@code .schematomcp/schema.json}.
 * When it does, that snapshot is the baseline; otherwise the saved tool plan is used so an older
 * project still gets a useful report.</p>
 */
final class DriftCheck {

    private DriftCheck() {
    }

    /**
     * Compares the schema a project was generated from against a freshly introspected model.
     *
     * @param saved saved plan being reopened
     * @param live  freshly introspected schema
     * @return the drift report, or {@code null} when there is nothing to compare
     */
    static DriftReport forRestore(PlanFile saved, SchemaModel live) {
        if (saved == null || saved.plan() == null || live == null) {
            return null;
        }
        try {
            SchemaModel current = SchemaSnapshot.withoutHidden(live, saved.selection());
            Optional<SchemaModel> snapshot = snapshotFor(saved);
            if (snapshot.isPresent()) {
                return SchemaDiff.compare(snapshot.get(), current, saved.plan());
            }
            return SchemaDiff.compareToPlan(current, saved.plan());
        } catch (RuntimeException e) {
            return null;
        }
    }

    /**
     * Loads the schema snapshot stored in the project referenced by a saved plan.
     *
     * @param saved saved plan being reopened
     * @return the snapshot when the project has one, otherwise empty
     */
    static Optional<SchemaModel> snapshotFor(PlanFile saved) {
        if (saved == null || saved.output() == null) {
            return Optional.empty();
        }
        String outputDir = saved.output().outputDir();
        if (outputDir == null || outputDir.isBlank()) {
            return Optional.empty();
        }
        try {
            return SchemaSnapshot.loadIfPresent(Path.of(outputDir));
        } catch (IOException | RuntimeException e) {
            return Optional.empty();
        }
    }
}
