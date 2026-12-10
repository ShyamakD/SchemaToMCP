package com.schematomcp.drift;

import com.schematomcp.core.CancellationToken;
import com.schematomcp.core.GenerationPipeline;
import com.schematomcp.core.GenerationRequest;
import com.schematomcp.core.PipelineException;
import com.schematomcp.core.PlanFile;
import com.schematomcp.core.ProgressListener;
import com.schematomcp.core.SchemaSnapshot;
import com.schematomcp.core.Stage;
import com.schematomcp.db.ConnectionConfig;
import com.schematomcp.db.SimpleConnectionPool;
import com.schematomcp.model.SchemaModel;
import java.io.IOException;
import java.nio.file.Path;
import java.util.Optional;

/**
 * Checks a generated project directory for schema drift against its saved snapshot and plan.
 */
public final class DriftChecker {

    private final ConnectionConfig config;

    /**
     * Creates a checker.
     *
     * @param config database connection settings (may be overridden by plan values)
     */
    public DriftChecker(ConnectionConfig config) {
        this.config = config;
    }

    /**
     * Result of a drift check.
     *
     * @param plan          loaded plan file
     * @param live          live schema model
     * @param report        drift report
     * @param liveFingerprint fingerprint of the live model
     */
    public record Result(PlanFile plan, SchemaModel live, DriftReport report,
                         String liveFingerprint) {
    }

    /**
     * Checks for drift.
     *
     * @param projectDir project directory containing {@code .schematomcp/plan.json}
     * @param listener   progress listener
     * @param token      cancellation token
     * @return check result
     * @throws PipelineException when the plan cannot be loaded or introspection fails
     */
    public Result check(Path projectDir, ProgressListener listener, CancellationToken token)
            throws PipelineException {
        ProgressListener progress = listener == null ? ProgressListener.NOOP : listener;
        CancellationToken cancel = token == null ? new CancellationToken() : token;
        Path planPath = projectDir.resolve(".schematomcp").resolve("plan.json");
        PlanFile planFile;
        try {
            planFile = PlanFile.load(planPath);
        } catch (IOException e) {
            throw new PipelineException(Stage.INTROSPECT, 1,
                    "No plan.json in " + projectDir + "; is this a generated project?", e);
        }
        GenerationRequest request = new GenerationRequest(config, planFile.schema(), null, null,
                planFile.output(), false);
        GenerationPipeline pipeline = new GenerationPipeline();
        SchemaModel live;
        SimpleConnectionPool pool = new SimpleConnectionPool(config::open);
        try {
            live = pipeline.introspect(request, pool, progress, cancel);
        } catch (PipelineException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new PipelineException(Stage.INTROSPECT, GenerationPipeline.EXIT_IO,
                    "Introspection failed: " + e.getMessage(), e);
        } finally {
            pool.shutdown();
        }
        SchemaModel liveVisible = SchemaSnapshot.withoutHidden(live, planFile.selection());
        DriftReport report;
        try {
            Optional<SchemaModel> before = SchemaSnapshot.loadIfPresent(projectDir);
            if (before.isPresent()) {
                report = SchemaDiff.compare(before.get(), liveVisible, planFile.plan());
            } else {
                report = SchemaDiff.compareToPlan(liveVisible, planFile.plan());
            }
        } catch (IOException e) {
            throw new PipelineException(Stage.INTROSPECT, GenerationPipeline.EXIT_IO,
                    "Cannot read " + SchemaSnapshot.PATH + ": " + e.getMessage(), e);
        }
        return new Result(planFile, live, report, SchemaSnapshot.fingerprint(liveVisible));
    }
}
