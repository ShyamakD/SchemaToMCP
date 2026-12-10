package com.schematomcp.core;

import com.schematomcp.ai.DescriptionEnhancer;
import com.schematomcp.ai.EnhanceResult;
import com.schematomcp.codegen.CodeGenerator;
import com.schematomcp.db.SchemaIntrospector;
import com.schematomcp.db.SimpleConnectionPool;
import com.schematomcp.io.AtomicPublisher;
import com.schematomcp.io.DeleteTreeVisitor;
import com.schematomcp.model.CompileReport;
import com.schematomcp.model.QueryCheck;
import com.schematomcp.model.SchemaModel;
import com.schematomcp.model.ToolDef;
import com.schematomcp.model.ToolPlan;
import com.schematomcp.model.ValidationReport;
import com.schematomcp.plan.PlannerOptions;
import com.schematomcp.plan.Selection;
import com.schematomcp.plan.ToolPlanner;
import com.schematomcp.validate.CompileChecker;
import com.schematomcp.validate.QueryValidator;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Runs the generation engine end to end: introspect, plan, enhance (optional), validate, render,
 * compile and publish.
 *
 * <p>The pipeline owns a {@link SimpleConnectionPool} for the duration of a run and always shuts
 * it down. Every stage reports lifecycle events on the supplied {@link ProgressListener}; the AI
 * enhancement stage is reported as {@link StageResult#SKIPPED} when no enhancer is configured and
 * otherwise improves only the titles and descriptions of the plan. Failures are translated into
 * {@link PipelineException}s carrying the failing stage and the process exit code defined by the
 * CLI contract.</p>
 *
 * <p>Rendering happens in a sibling staging directory of the target. Any failure or
 * cancellation after that directory exists deletes it again, so the target is left exactly as
 * it was.</p>
 */
public final class GenerationPipeline {

    /** Exit code for database connection errors. */
    public static final int EXIT_DB = 2;
    /** Exit code for failed query validation. */
    public static final int EXIT_VALIDATION = 3;
    /** Exit code for failed in-process compilation. */
    public static final int EXIT_COMPILE = 4;
    /** Exit code for I/O failures. */
    public static final int EXIT_IO = 5;
    /** Exit code for schema drift (`--check`). */
    public static final int EXIT_DRIFT = 6;
    /** Exit code for cancellation. */
    public static final int EXIT_CANCELLED = 130;

    private static final int RENDER_THREADS =
            Math.max(1, Math.min(8, Runtime.getRuntime().availableProcessors()));

    /**
     * Test hooks called at points where failures can be injected.
     */
    public interface Hooks {

        /**
         * Called once the staging directory exists and rendering is about to start.
         *
         * @param stagingDir staging directory
         * @throws IOException to abort the pipeline with an I/O failure
         */
        default void afterRenderStarted(Path stagingDir) throws IOException {
        }

        /**
         * Called after compilation and before the staging directory is published.
         *
         * @param stagingDir fully rendered and compiled staging directory
         * @throws IOException to abort the pipeline with an I/O failure
         */
        default void beforePublish(Path stagingDir) throws IOException {
        }
    }

    private final Hooks hooks;
    private final DescriptionEnhancer enhancer;

    /**
     * Creates a pipeline without test hooks and without AI description enhancement.
     */
    public GenerationPipeline() {
        this(new Hooks() {
        }, null);
    }

    /**
     * Creates a pipeline with test hooks and without AI description enhancement.
     *
     * @param hooks hooks invoked during rendering and publishing; {@code null} means none
     */
    public GenerationPipeline(Hooks hooks) {
        this(hooks, null);
    }

    /**
     * Creates a pipeline with test hooks and an optional AI description enhancer.
     *
     * @param hooks    hooks invoked during rendering and publishing; {@code null} means none
     * @param enhancer enhancer run in the ENHANCE stage, or {@code null} to skip the stage
     */
    public GenerationPipeline(Hooks hooks, DescriptionEnhancer enhancer) {
        this.hooks = hooks == null ? new Hooks() {
        } : hooks;
        this.enhancer = enhancer;
    }

    /**
     * Creates a pipeline that runs AI description enhancement with no test hooks.
     *
     * @param enhancer enhancer run in the ENHANCE stage, or {@code null} to skip the stage
     * @return a pipeline using the enhancer
     */
    public static GenerationPipeline withEnhancer(DescriptionEnhancer enhancer) {
        return new GenerationPipeline(null, enhancer);
    }

    /**
     * Runs the whole pipeline for one request.
     *
     * @param request  generation request
     * @param listener progress listener, may be {@code null}
     * @param token    cancellation token, may be {@code null}
     * @return the result of a successful run
     * @throws PipelineException when a stage fails or the run is cancelled
     */
    public GenerationResult run(GenerationRequest request, ProgressListener listener,
                                CancellationToken token) throws PipelineException {
        Objects.requireNonNull(request, "request");
        ProgressListener progress = listener == null ? ProgressListener.NOOP : listener;
        CancellationToken cancel = token == null ? new CancellationToken() : token;
        long startNanos = System.nanoTime();

        SimpleConnectionPool pool = new SimpleConnectionPool(request.config()::open);
        Stage stage = Stage.INTROSPECT;
        boolean stageOpen = false;
        SchemaModel model;
        ToolPlan plan;
        try {
            progress.stageStarted(stage, 0);
            stageOpen = true;
            cancel.throwIfCancelled();
            model = introspect(request, pool, suppress(progress, Stage.INTROSPECT), cancel);
            progress.stageFinished(stage, StageResult.SUCCESS);
            stageOpen = false;

            stage = Stage.PLAN;
            progress.stageStarted(stage, 0);
            stageOpen = true;
            cancel.throwIfCancelled();
            plan = plan(model, request);
            progress.stageFinished(stage, StageResult.SUCCESS);
            stageOpen = false;
        } catch (PipelineException e) {
            finishOpenStage(progress, stage, stageOpen, e.exitCode(), cancel);
            throw e;
        } catch (CancellationException e) {
            finishOpenStage(progress, stage, stageOpen, EXIT_CANCELLED, cancel);
            throw new PipelineException(stage, EXIT_CANCELLED, "Cancelled", e);
        } catch (RuntimeException e) {
            finishOpenStage(progress, stage, stageOpen, EXIT_IO, cancel);
            throw failure(stage, e, cancel, EXIT_IO, "Unexpected error");
        } finally {
            pool.shutdown();
        }
        return runStages(request, model, plan, progress, cancel, startNanos);
    }

    /**
     * Runs only the post-planning stages for an already edited plan: optional enhance, validate,
     * render, compile and publish.
     *
     * <p>The caller has already introspected the schema and built the plan, for example on the
     * GUI Tool Map screen. This method creates and always shuts down its own connection pool. It
     * shares its rollback, cancellation, exit-code mapping and staging cleanup with
     * {@link #run(GenerationRequest, ProgressListener, CancellationToken)}.</p>
     *
     * @param request  generation request
     * @param model    introspected schema
     * @param plan     edited tool plan to generate
     * @param listener progress listener, may be {@code null}
     * @param token    cancellation token, may be {@code null}
     * @return the result of a successful run
     * @throws PipelineException when a stage fails or the run is cancelled
     */
    public GenerationResult generate(GenerationRequest request, SchemaModel model, ToolPlan plan,
                                     ProgressListener listener, CancellationToken token)
            throws PipelineException {
        Objects.requireNonNull(request, "request");
        Objects.requireNonNull(model, "model");
        Objects.requireNonNull(plan, "plan");
        ProgressListener progress = listener == null ? ProgressListener.NOOP : listener;
        CancellationToken cancel = token == null ? new CancellationToken() : token;
        return runStages(request, model, plan, progress, cancel, System.nanoTime());
    }

    private GenerationResult runStages(GenerationRequest request, SchemaModel model, ToolPlan plan,
                                       ProgressListener progress, CancellationToken cancel,
                                       long startNanos) throws PipelineException {
        SimpleConnectionPool pool = new SimpleConnectionPool(request.config()::open);
        Stage stage = Stage.ENHANCE;
        boolean stageOpen = false;
        Path staging = null;
        ToolPlan effectivePlan = plan;
        try {
            progress.stageStarted(stage, 0);
            stageOpen = true;
            cancel.throwIfCancelled();
            if (enhancer == null) {
                progress.log(LogLevel.INFO, "AI description enhancement skipped: not configured");
                progress.stageFinished(stage, StageResult.SKIPPED);
            } else {
                try {
                    EnhanceResult enhanced = enhancer.enhance(plan, model, progress, cancel);
                    effectivePlan = enhanced.plan();
                    progress.log(LogLevel.INFO,
                            "AI enhanced " + enhanced.changes().size() + " tool description(s)");
                    progress.stageFinished(stage, StageResult.SUCCESS);
                } catch (CancellationException e) {
                    throw e;
                } catch (RuntimeException e) {
                    progress.log(LogLevel.WARN,
                            "AI description enhancement failed; keeping deterministic text: "
                                    + message(e));
                    progress.stageFinished(stage, StageResult.SUCCESS);
                }
            }
            stageOpen = false;

            stage = Stage.VALIDATE;
            progress.stageStarted(stage, enabledToolCount(effectivePlan));
            stageOpen = true;
            cancel.throwIfCancelled();
            ValidationReport validation = validate(effectivePlan, model, pool,
                    suppress(progress, Stage.VALIDATE), cancel);
            if (!validation.allPassed()) {
                progress.stageFinished(stage, StageResult.FAILED);
                stageOpen = false;
                throw new PipelineException(stage, EXIT_VALIDATION, validationMessage(validation),
                        null);
            }
            progress.stageFinished(stage, StageResult.SUCCESS);
            stageOpen = false;

            if (request.dryRun()) {
                skip(progress, Stage.RENDER);
                skip(progress, Stage.COMPILE);
                skip(progress, Stage.PUBLISH);
                return new GenerationResult(effectivePlan, validation,
                        new CompileReport(true, List.of("Skipped (dry run)")), null, null, 0,
                        elapsed(startNanos), effectivePlan.warnings());
            }

            Path target = Path.of(request.output().outputDir()).toAbsolutePath().normalize();
            stage = Stage.RENDER;
            staging = AtomicPublisher.stagingDirFor(target);
            AtomicPublisher.registerStagingCleanup(staging);
            progress.stageStarted(stage, 0);
            stageOpen = true;
            cancel.throwIfCancelled();
            Files.createDirectories(staging);
            hooks.afterRenderStarted(staging);
            List<Path> files;
            ExecutorService renderExecutor = Executors.newFixedThreadPool(RENDER_THREADS);
            try {
                files = new CodeGenerator(renderExecutor).render(effectivePlan, model,
                        request.output(),
                        request.selection() == null
                                ? Selection.defaults(model) : request.selection(),
                        request.config().jdbcUrl(), request.config().user(), staging,
                        suppress(progress, Stage.RENDER), cancel);
            } finally {
                renderExecutor.shutdownNow();
            }
            progress.stageFinished(stage, StageResult.SUCCESS);
            stageOpen = false;

            stage = Stage.COMPILE;
            progress.stageStarted(stage, 0);
            stageOpen = true;
            cancel.throwIfCancelled();
            CompileReport compile = new CompileChecker().check(staging, progress);
            if (!compile.ok()) {
                progress.stageFinished(stage, StageResult.FAILED);
                stageOpen = false;
                throw new PipelineException(stage, EXIT_COMPILE, compileMessage(compile), null);
            }
            CompileChecker.deleteClasses(staging);
            progress.stageFinished(stage, StageResult.SUCCESS);
            stageOpen = false;

            stage = Stage.PUBLISH;
            progress.stageStarted(stage, 0);
            stageOpen = true;
            cancel.throwIfCancelled();
            hooks.beforePublish(staging);
            AtomicPublisher.PublishResult published =
                    new AtomicPublisher(request.output().overwrite())
                            .publish(staging, target, progress);
            staging = null;
            progress.stageFinished(stage, StageResult.SUCCESS);
            stageOpen = false;

            return new GenerationResult(effectivePlan, validation, compile, target,
                    published.backup(), files.size() + 3, elapsed(startNanos),
                    effectivePlan.warnings());
        } catch (PipelineException e) {
            finishOpenStage(progress, stage, stageOpen, e.exitCode(), cancel);
            cleanupStaging(staging);
            throw e;
        } catch (CancellationException e) {
            finishOpenStage(progress, stage, stageOpen, EXIT_CANCELLED, cancel);
            cleanupStaging(staging);
            throw new PipelineException(stage, EXIT_CANCELLED, "Cancelled", e);
        } catch (IOException e) {
            finishOpenStage(progress, stage, stageOpen, EXIT_IO, cancel);
            cleanupStaging(staging);
            throw failure(stage, e, cancel, EXIT_IO, "I/O error");
        } catch (RuntimeException e) {
            finishOpenStage(progress, stage, stageOpen, EXIT_IO, cancel);
            cleanupStaging(staging);
            throw failure(stage, e, cancel, EXIT_IO, "Unexpected error");
        } finally {
            pool.shutdown();
        }
    }

    /**
     * Runs the introspection stage.
     *
     * @param request  generation request
     * @param pool     connection pool to borrow from
     * @param listener progress listener, may be {@code null}
     * @param token    cancellation token, may be {@code null}
     * @return the introspected schema model
     * @throws PipelineException when the database cannot be read or the run is cancelled
     */
    public SchemaModel introspect(GenerationRequest request, SimpleConnectionPool pool,
                                  ProgressListener listener, CancellationToken token)
            throws PipelineException {
        Objects.requireNonNull(request, "request");
        Objects.requireNonNull(pool, "pool");
        ProgressListener progress = listener == null ? ProgressListener.NOOP : listener;
        CancellationToken cancel = token == null ? new CancellationToken() : token;
        String schema = request.schema() != null ? request.schema() : request.config().schema();
        try {
            return new SchemaIntrospector(pool, pool.maxSize()).introspect(schema, progress,
                    cancel);
        } catch (SQLException e) {
            throw failure(Stage.INTROSPECT, e, cancel, EXIT_DB, "Introspection failed");
        } catch (CancellationException e) {
            throw new PipelineException(Stage.INTROSPECT, EXIT_CANCELLED, "Cancelled", e);
        } catch (RuntimeException e) {
            throw failure(Stage.INTROSPECT, e, cancel, EXIT_IO, "Introspection failed");
        }
    }

    /**
     * Runs the planning stage.
     *
     * <p>Uses the request selection when present and {@link Selection#defaults} otherwise.</p>
     *
     * @param model   introspected schema
     * @param request generation request
     * @return the planned tools
     */
    public ToolPlan plan(SchemaModel model, GenerationRequest request) {
        Objects.requireNonNull(model, "model");
        Objects.requireNonNull(request, "request");
        Selection selection = request.selection() != null
                ? request.selection() : Selection.defaults(model);
        PlannerOptions options = request.options();
        if (options == null) {
            OutputOptions output = request.output();
            options = output == null
                    ? new PlannerOptions("mcp-server", "mcpserver")
                    : new PlannerOptions(output.serverName(), output.javaPackage());
        }
        return ToolPlanner.plan(model, selection, options);
    }

    /**
     * Runs the validation stage.
     *
     * @param plan     planned tools
     * @param model    introspected schema
     * @param pool     connection pool to borrow from
     * @param listener progress listener, may be {@code null}
     * @param token    cancellation token, may be {@code null}
     * @return the validation report
     * @throws PipelineException when validation cannot run or the run is cancelled
     */
    public ValidationReport validate(ToolPlan plan, SchemaModel model, SimpleConnectionPool pool,
                                     ProgressListener listener, CancellationToken token)
            throws PipelineException {
        Objects.requireNonNull(plan, "plan");
        Objects.requireNonNull(model, "model");
        Objects.requireNonNull(pool, "pool");
        ProgressListener progress = listener == null ? ProgressListener.NOOP : listener;
        CancellationToken cancel = token == null ? new CancellationToken() : token;
        try {
            return new QueryValidator(pool, pool.maxSize()).validate(plan, model, progress, cancel);
        } catch (CancellationException e) {
            throw new PipelineException(Stage.VALIDATE, EXIT_CANCELLED, "Cancelled", e);
        } catch (RuntimeException e) {
            throw failure(Stage.VALIDATE, e, cancel, EXIT_DB, "Validation failed");
        }
    }

    private static PipelineException failure(Stage stage, Throwable error,
                                             CancellationToken token, int exitCode,
                                             String prefix) {
        if (token.isCancelled()) {
            return new PipelineException(stage, EXIT_CANCELLED, "Cancelled", error);
        }
        int code = exitCode;
        if (error instanceof SQLException && (stage == Stage.INTROSPECT || stage == Stage.VALIDATE)) {
            code = EXIT_DB;
        }
        return new PipelineException(stage, code, prefix + ": " + message(error), error);
    }

    private static void finishOpenStage(ProgressListener listener, Stage stage, boolean open,
                                        int exitCode, CancellationToken token) {
        if (!open) {
            return;
        }
        StageResult result = exitCode == EXIT_CANCELLED || token.isCancelled()
                ? StageResult.CANCELLED : StageResult.FAILED;
        listener.stageFinished(stage, result);
    }

    private static void cleanupStaging(Path staging) {
        if (staging == null) {
            return;
        }
        try {
            DeleteTreeVisitor.deleteRecursively(staging);
        } catch (IOException ignored) {
            // Best effort: the shutdown hook retries leftover staging directories.
        } finally {
            AtomicPublisher.unregisterStagingCleanup(staging);
        }
    }

    private static void skip(ProgressListener listener, Stage stage) {
        listener.stageStarted(stage, 0);
        listener.stageFinished(stage, StageResult.SKIPPED);
    }

    private static int enabledToolCount(ToolPlan plan) {
        return (int) plan.tools().stream().filter(ToolDef::enabled).count();
    }

    private static String validationMessage(ValidationReport report) {
        StringBuilder message = new StringBuilder("Validation failed for ")
                .append(report.failures().size()).append(" tool(s):");
        for (QueryCheck check : report.failures()) {
            message.append(System.lineSeparator()).append("  ").append(check.toolName())
                    .append(": ").append(check.error());
        }
        return message.toString();
    }

    private static String compileMessage(CompileReport report) {
        String diagnostics = String.join(System.lineSeparator(), report.diagnostics());
        return diagnostics.isEmpty()
                ? "Compilation failed" : "Compilation failed:" + System.lineSeparator() + diagnostics;
    }

    private static Duration elapsed(long startNanos) {
        return Duration.ofNanos(System.nanoTime() - startNanos);
    }

    private static String message(Throwable throwable) {
        String message = throwable.getMessage();
        return message == null || message.isBlank()
                ? throwable.getClass().getSimpleName() : message;
    }

    private static ProgressListener suppress(ProgressListener delegate, Stage suppressed) {
        return new ProgressListener() {
            @Override
            public void stageStarted(Stage stage, int totalUnits) {
                if (stage != suppressed) {
                    delegate.stageStarted(stage, totalUnits);
                }
            }

            @Override
            public void unitCompleted(Stage stage, String unitName) {
                delegate.unitCompleted(stage, unitName);
            }

            @Override
            public void log(LogLevel level, String message) {
                delegate.log(level, message);
            }

            @Override
            public void stageFinished(Stage stage, StageResult result) {
                if (stage != suppressed) {
                    delegate.stageFinished(stage, result);
                }
            }
        };
    }
}
