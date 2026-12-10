package com.schematomcp.gui.live;

import com.schematomcp.core.CancellationToken;
import com.schematomcp.core.GenerationResult;
import com.schematomcp.core.ProgressListener;
import com.schematomcp.core.SchemaSnapshot;
import com.schematomcp.db.ConnectionConfig;
import com.schematomcp.db.SchemaIntrospector;
import com.schematomcp.db.SimpleConnectionPool;
import com.schematomcp.gui.WizardState;
import com.schematomcp.gui.screens.LiveUpdate;
import com.schematomcp.model.SchemaModel;
import com.schematomcp.plan.Selection;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.Objects;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import javafx.application.Platform;
import javafx.scene.Node;

/**
 * Watches the connected database and keeps the wizard in sync with schema changes.
 *
 * <p>A single daemon scheduler introspects the schema every five seconds with a short-lived
 * {@link SimpleConnectionPool}. When the normalized fingerprint differs from the model in
 * {@link WizardState}, the change is applied on the JavaFX thread and, when the project has been
 * generated and auto-regeneration is enabled, the project is regenerated in the background with
 * the user's tool edits preserved.</p>
 *
 * <p>All state mutations happen on the JavaFX application thread. The monitor is inert until
 * {@link #start()} is called and can be stopped and started again.</p>
 */
public final class LiveSchemaMonitor {

    private static final int POLL_SECONDS = 5;
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm:ss");

    private final WizardState state;
    private final LiveStatusBar statusBar = new LiveStatusBar();
    private final LiveRegenerator regenerator;
    private final AtomicBoolean tickInProgress = new AtomicBoolean();

    private volatile ScheduledExecutorService polling;
    private volatile boolean stopped = true;
    private volatile String failedFingerprint;

    /**
     * Creates a monitor for the given wizard state.
     *
     * @param state shared wizard state
     * @throws NullPointerException if {@code state} is {@code null}
     */
    public LiveSchemaMonitor(WizardState state) {
        this.state = Objects.requireNonNull(state, "state");
        this.regenerator = new LiveRegenerator(state, this::onRegenerated,
                this::onRegenerationFailed);
    }

    /**
     * Returns the compact Live and Auto-regenerate controls for the status bar.
     *
     * @return status bar node
     */
    public Node statusNode() {
        return statusBar.node();
    }

    /**
     * Starts background polling. Calling this method while it is already running has no effect.
     */
    public synchronized void start() {
        if (polling != null && !polling.isShutdown()) {
            return;
        }
        stopped = false;
        ScheduledExecutorService executor = Executors.newSingleThreadScheduledExecutor(runnable -> {
            Thread thread = new Thread(runnable, "live-schema-monitor");
            thread.setDaemon(true);
            return thread;
        });
        polling = executor;
        executor.scheduleWithFixedDelay(this::scheduledTick, POLL_SECONDS, POLL_SECONDS,
                TimeUnit.SECONDS);
    }

    /**
     * Stops polling and cancels a regeneration that is still running. Safe to call twice.
     */
    public synchronized void stop() {
        stopped = true;
        ScheduledExecutorService executor = polling;
        polling = null;
        if (executor != null) {
            executor.shutdownNow();
        }
        regenerator.cancel();
        tickInProgress.set(false);
    }

    private void scheduledTick() {
        if (stopped || !tickInProgress.compareAndSet(false, true)) {
            return;
        }
        Platform.runLater(this::beginTick);
    }

    private void beginTick() {
        if (stopped || polling == null) {
            tickInProgress.set(false);
            return;
        }
        if (!statusBar.live()) {
            statusBar.showNotConnected();
            tickInProgress.set(false);
            return;
        }
        ConnectionConfig config = state.config().get();
        SchemaModel model = state.model().get();
        if (config == null || model == null) {
            statusBar.showNotConnected();
            tickInProgress.set(false);
            return;
        }
        if (state.generating().get()) {
            tickInProgress.set(false);
            return;
        }
        String schema = state.schema().get();
        if (schema == null || schema.isBlank()) {
            schema = config.schema();
        }
        Selection selection = state.selection().get();
        String baseline = SchemaSnapshot.fingerprint(
                SchemaSnapshot.withoutHidden(model, selection));
        TickContext context = new TickContext(config, schema, model, selection, baseline);
        ScheduledExecutorService executor = polling;
        if (executor == null) {
            tickInProgress.set(false);
            return;
        }
        try {
            executor.execute(() -> runTick(context));
        } catch (RejectedExecutionException e) {
            tickInProgress.set(false);
        }
    }

    private void runTick(TickContext context) {
        try {
            SchemaModel live;
            SimpleConnectionPool pool = new SimpleConnectionPool(context.config()::open);
            try {
                live = new SchemaIntrospector(pool, pool.maxSize())
                        .introspect(context.schema(), ProgressListener.NOOP,
                                new CancellationToken());
            } finally {
                pool.shutdown();
            }
            String liveFingerprint = SchemaSnapshot.fingerprint(
                    SchemaSnapshot.withoutHidden(live, context.selection()));
            if (liveFingerprint.equals(context.baselineFingerprint())
                    || liveFingerprint.equals(failedFingerprint)) {
                Platform.runLater(() -> {
                    if (!stopped) {
                        statusBar.showChecked(LocalTime.now().format(TIME));
                    }
                    tickInProgress.set(false);
                });
                return;
            }
            Platform.runLater(() -> applyLiveModel(context, live));
        } catch (Exception e) {
            Platform.runLater(() -> {
                if (!stopped) {
                    statusBar.showUnreachable();
                }
                tickInProgress.set(false);
            });
        }
    }

    private void applyLiveModel(TickContext context, SchemaModel live) {
        try {
            if (stopped || polling == null || state.generating().get()) {
                return;
            }
            SchemaModel model = state.model().get();
            if (model != context.model()) {
                return;
            }
            Selection selection = state.selection().get();
            String currentFingerprint = SchemaSnapshot.fingerprint(
                    SchemaSnapshot.withoutHidden(model, selection));
            String liveFingerprint = SchemaSnapshot.fingerprint(
                    SchemaSnapshot.withoutHidden(live, selection));
            if (currentFingerprint.equals(liveFingerprint)
                    || liveFingerprint.equals(failedFingerprint)) {
                statusBar.showChecked(LocalTime.now().format(TIME));
                return;
            }
            LiveUpdate.Outcome outcome = LiveUpdate.apply(state, model, live);
            failedFingerprint = null;
            statusBar.showChanged(LocalTime.now().format(TIME));
            if (statusBar.autoRegenerate() && hasGeneratedProject()
                    && regenerator.start(outcome)) {
                statusBar.showRegenerating();
            }
        } catch (RuntimeException e) {
            statusBar.showUnreachable();
        } finally {
            tickInProgress.set(false);
        }
    }

    private boolean hasGeneratedProject() {
        var output = state.output().get();
        if (output == null || output.outputDir() == null || output.outputDir().isBlank()) {
            return false;
        }
        try {
            return Files.isRegularFile(Path.of(output.outputDir())
                    .resolve(".schematomcp").resolve("plan.json"));
        } catch (RuntimeException e) {
            return false;
        }
    }

    private void onRegenerated(GenerationResult result, String notice) {
        state.generating().set(false);
        if (stopped) {
            return;
        }
        failedFingerprint = null;
        state.result().set(result);
        state.notice().set(notice + ". Project regenerated.");
        state.drift().set(null);
        state.regenerated().set(state.regenerated().get() + 1);
        state.liveRevision().set(state.liveRevision().get() + 1);
        statusBar.showChecked(LocalTime.now().format(TIME));
    }

    private void onRegenerationFailed(String notice, String fingerprint, String message,
                                      CancellationToken token) {
        state.generating().set(false);
        if (stopped || token.isCancelled()) {
            return;
        }
        failedFingerprint = fingerprint;
        state.notice().set(notice + ". Regeneration failed: " + oneLine(message));
        state.liveRevision().set(state.liveRevision().get() + 1);
        statusBar.showChanged(LocalTime.now().format(TIME));
    }

    private static String oneLine(String message) {
        if (message == null || message.isBlank()) {
            return "unknown error";
        }
        return message.replace('\n', ' ').replace('\r', ' ').trim();
    }

    private record TickContext(ConnectionConfig config, String schema, SchemaModel model,
                               Selection selection, String baselineFingerprint) {
    }
}
