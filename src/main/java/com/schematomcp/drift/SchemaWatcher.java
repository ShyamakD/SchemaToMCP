package com.schematomcp.drift;

import com.schematomcp.ai.DescriptionEnhancer;
import com.schematomcp.core.CancellationToken;
import com.schematomcp.core.GenerationPipeline;
import com.schematomcp.core.LogLevel;
import com.schematomcp.core.PipelineException;
import com.schematomcp.core.ProgressListener;
import com.schematomcp.db.ConnectionConfig;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Objects;
import java.util.function.Consumer;

/**
 * Polls a generated project directory for schema drift and regenerates it when detected.
 */
public final class SchemaWatcher {

    /**
     * Sleep abstraction used for testability.
     */
    @FunctionalInterface
    public interface Sleeper {
        /**
         * Sleeps for the given duration.
         *
         * @param duration how long to sleep
         * @throws InterruptedException when interrupted while sleeping
         */
        void sleep(Duration duration) throws InterruptedException;
    }

    private final ConnectionConfig config;
    private final DescriptionEnhancer enhancer;
    private final Duration interval;
    private final Sleeper sleeper;

    /**
     * Creates a watcher.
     *
     * @param config    connection config
     * @param enhancer  optional enhancer
     * @param interval  polling interval
     * @param sleeper   sleep implementation
     */
    public SchemaWatcher(ConnectionConfig config, DescriptionEnhancer enhancer, Duration interval,
                         Sleeper sleeper) {
        this.config = Objects.requireNonNull(config, "config");
        this.enhancer = enhancer;
        this.interval = Objects.requireNonNull(interval, "interval");
        this.sleeper = Objects.requireNonNull(sleeper, "sleeper");
    }

    /**
     * Creates a watcher that sleeps on the current thread.
     *
     * @param config   connection config
     * @param enhancer optional enhancer
     * @param interval polling interval
     */
    public SchemaWatcher(ConnectionConfig config, DescriptionEnhancer enhancer, Duration interval) {
        this(config, enhancer, interval, d -> {
            try {
                Thread.sleep(d.toMillis());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw e;
            }
        });
    }

    /**
     * Watches a project directory until cancelled or interrupted.
     *
     * @param projectDir project directory
     * @param listener   progress listener
     * @param token      cancellation token
     * @param onSync     callback invoked after each successful regeneration
     */
    public void watch(Path projectDir, ProgressListener listener, CancellationToken token,
                      Consumer<SchemaSync.Result> onSync) {
        Objects.requireNonNull(projectDir, "projectDir");
        Objects.requireNonNull(onSync, "onSync");
        ProgressListener progress = listener == null ? ProgressListener.NOOP : listener;
        CancellationToken cancel = token == null ? new CancellationToken() : token;
        String lastHandledFingerprint = null;
        String lastFailedFingerprint = null;
        while (!cancel.isCancelled()) {
            String liveFingerprint = null;
            try {
                DriftChecker checker = new DriftChecker(config);
                DriftChecker.Result checked = checker.check(projectDir, progress, cancel);
                liveFingerprint = checked.liveFingerprint();
                boolean shouldSync = true;
                if (Objects.equals(liveFingerprint, lastHandledFingerprint)) {
                    shouldSync = false;
                }
                if (Objects.equals(liveFingerprint, lastFailedFingerprint)) {
                    shouldSync = false;
                }
                if (shouldSync) {
                    SchemaSync sync = new SchemaSync(config, enhancer);
                    SchemaSync.Result result = sync.sync(projectDir, progress, cancel);
                    if (result.changed()) {
                        progress.log(LogLevel.INFO, "Schema change detected; project regenerated");
                        onSync.accept(result);
                        lastHandledFingerprint = liveFingerprint;
                        lastFailedFingerprint = null;
                    } else {
                        lastHandledFingerprint = liveFingerprint;
                        lastFailedFingerprint = null;
                    }
                }
            } catch (PipelineException e) {
                if (e.exitCode() == GenerationPipeline.EXIT_CANCELLED) {
                    return;
                }
                if (e.exitCode() == GenerationPipeline.EXIT_DB) {
                    progress.log(LogLevel.WARN, "Watcher DB error (will retry): " + e.getMessage());
                } else {
                    progress.log(LogLevel.WARN, "Watcher sync error: " + e.getMessage());
                    if (liveFingerprint != null) {
                        lastFailedFingerprint = liveFingerprint;
                    }
                }
            } catch (RuntimeException e) {
                progress.log(LogLevel.WARN, "Watcher error: " + e.getMessage());
            }
            try {
                sleeper.sleep(interval);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }
}
