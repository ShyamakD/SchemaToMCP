package com.schematomcp.gui.live;

import com.schematomcp.core.CancellationToken;
import com.schematomcp.core.GenerationPipeline;
import com.schematomcp.core.GenerationRequest;
import com.schematomcp.core.GenerationResult;
import com.schematomcp.core.OutputOptions;
import com.schematomcp.core.PipelineException;
import com.schematomcp.core.ProgressListener;
import com.schematomcp.core.SchemaSnapshot;
import com.schematomcp.db.ConnectionConfig;
import com.schematomcp.gui.WizardState;
import com.schematomcp.gui.screens.LiveUpdate;
import com.schematomcp.history.HistoryEntry;
import com.schematomcp.history.HistoryStore;
import com.schematomcp.model.SchemaModel;
import com.schematomcp.model.ToolDef;
import com.schematomcp.model.ToolPlan;
import com.schematomcp.plan.PlannerOptions;
import java.io.IOException;
import java.util.Objects;
import javafx.application.Platform;

/**
 * Runs one background regeneration for a live schema change.
 *
 * <p>The job is started on the JavaFX thread and reports back through handlers that are also
 * invoked on the JavaFX thread. The output options keep their directory, server and package but
 * force {@code overwrite=true} so the updated project replaces the previous one.</p>
 */
final class LiveRegenerator {

    interface SuccessHandler {

        void onSuccess(GenerationResult result, String notice);
    }

    interface FailureHandler {

        void onFailure(String notice, String fingerprint, String message, CancellationToken token);
    }

    private final WizardState state;
    private final SuccessHandler success;
    private final FailureHandler failure;
    private volatile CancellationToken token;
    private volatile Thread thread;

    LiveRegenerator(WizardState state, SuccessHandler success, FailureHandler failure) {
        this.state = Objects.requireNonNull(state, "state");
        this.success = Objects.requireNonNull(success, "success");
        this.failure = Objects.requireNonNull(failure, "failure");
    }

    /**
     * Starts a regeneration for the applied live change, if the project can be regenerated.
     *
     * @param outcome live update that was just applied
     * @return {@code true} when a background run was started
     */
    boolean start(LiveUpdate.Outcome outcome) {
        ConnectionConfig config = state.config().get();
        OutputOptions output = state.output().get();
        if (config == null || output == null || output.outputDir() == null
                || output.outputDir().isBlank()) {
            return false;
        }
        String schema = state.schema().get();
        if (schema == null || schema.isBlank()) {
            schema = config.schema();
        }
        final String resolvedSchema = schema;
        ToolPlan plan = outcome.plan();
        GenerationRequest request = new GenerationRequest(config, schema, outcome.selection(),
                new PlannerOptions(plan.serverName(), plan.javaPackage()),
                new OutputOptions(output.outputDir(), output.serverName(), output.javaPackage(),
                        output.groupId(), true), false);
        String fingerprint = SchemaSnapshot.fingerprint(
                SchemaSnapshot.withoutHidden(outcome.model(), outcome.selection()));
        CancellationToken created = new CancellationToken();
        token = created;
        state.generating().set(true);
        Thread worker = new Thread(() -> run(request, outcome.model(), plan, outcome.notice(),
                fingerprint, config, resolvedSchema, created), "live-schema-regenerate");
        worker.setDaemon(true);
        thread = worker;
        worker.start();
        return true;
    }

    /**
     * Cancels a running regeneration. Safe to call when nothing is running.
     */
    void cancel() {
        CancellationToken current = token;
        token = null;
        if (current != null) {
            current.cancel();
        }
        Thread worker = thread;
        if (worker != null) {
            worker.interrupt();
        }
    }

    private void run(GenerationRequest request, SchemaModel model,
                     ToolPlan plan, String notice, String fingerprint, ConnectionConfig config,
                     String schema, CancellationToken runToken) {
        try {
            GenerationResult result = new GenerationPipeline()
                    .generate(request, model, plan, ProgressListener.NOOP, runToken);
            recordHistory(result, config, schema);
            token = null;
            thread = null;
            Platform.runLater(() -> success.onSuccess(result, notice));
        } catch (PipelineException e) {
            failed(notice, fingerprint, e.getMessage(), runToken);
        } catch (RuntimeException e) {
            failed(notice, fingerprint,
                    e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage(),
                    runToken);
        }
    }

    private void failed(String notice, String fingerprint, String message,
                        CancellationToken runToken) {
        token = null;
        thread = null;
        Platform.runLater(() -> failure.onFailure(notice, fingerprint,
                message == null || message.isBlank() ? "unknown error" : message, runToken));
    }

    private static void recordHistory(GenerationResult result, ConnectionConfig config,
                                      String schema) {
        try {
            int enabled = (int) result.plan().tools().stream().filter(ToolDef::enabled).count();
            HistoryStore.defaultStore().record(HistoryEntry.from(result.plan().serverName(),
                    result.outputDir(), config.jdbcUrl(), schema, config.user(), enabled));
        } catch (IOException | RuntimeException ignored) {
            // History is a convenience; a failure here must not break regeneration.
        }
    }
}
