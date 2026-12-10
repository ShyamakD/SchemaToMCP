package com.schematomcp.gui.screens;

import com.schematomcp.core.CancellationToken;
import com.schematomcp.core.LogLevel;
import com.schematomcp.core.PlanFile;
import com.schematomcp.db.ConnectionConfig;
import com.schematomcp.db.ConnectionProbe;
import com.schematomcp.db.SchemaIntrospector;
import com.schematomcp.db.SimpleConnectionPool;
import com.schematomcp.gui.FxProgressAdapter;
import com.schematomcp.gui.PlanOpener;
import com.schematomcp.gui.WizardScreen;
import com.schematomcp.gui.WizardState;
import com.schematomcp.model.SchemaModel;
import com.schematomcp.plan.Selection;
import java.nio.file.Path;
import java.util.Objects;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CountDownLatch;
import javafx.application.Platform;
import javafx.beans.property.BooleanProperty;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.beans.value.ObservableBooleanValue;
import javafx.concurrent.Task;
import javafx.concurrent.WorkerStateEvent;
import javafx.scene.Node;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;

/**
 * Connect screen: collects PostgreSQL connection settings, probes the server and introspects the
 * chosen schema. Reopened projects are offered in a recent-projects list and by browsing for a
 * plan file; their saved settings are applied here while the password stays empty.
 *
 * <p>A background {@link ConnectionProbe} on the shared executor validates the fields. Only a
 * successful probe for the values that are currently visible enables the Next button. Next runs
 * {@link SchemaIntrospector} on the shared executor and, on success, publishes the configuration,
 * model and default selection into the shared {@link WizardState}.</p>
 */
public final class ConnectScreen implements WizardScreen {

    private final ConnectionForm form = new ConnectionForm();
    private final RecentProjectsView recent = new RecentProjectsView();
    private final BooleanProperty validProperty = new SimpleBooleanProperty(false);
    private final HBox root = new HBox(32);

    private WizardState state;
    private PlanFile appliedRestore;

    /**
     * Creates the connect screen and loads any remembered connection details.
     */
    public ConnectScreen() {
        form.setOnInvalidate(this::invalidate);
        form.setOnTest(this::runProbe);
        recent.setOnOpen(this::openPlan);
        Node formNode = form.content();
        if (formNode instanceof Region formRegion) {
            formRegion.setMinWidth(520);
            formRegion.setPrefWidth(640);
        }
        root.getChildren().addAll(formNode, recent.content());
        HBox.setHgrow(formNode, Priority.SOMETIMES);
        HBox.setHgrow(recent.content(), Priority.ALWAYS);
    }

    @Override
    public String title() {
        return "Connect";
    }

    @Override
    public Node content() {
        return root;
    }

    @Override
    public ObservableBooleanValue valid() {
        return validProperty;
    }

    @Override
    public void onEnter(WizardState state) {
        boolean newState = this.state != state;
        this.state = state;
        if (state == null) {
            return;
        }
        if (newState) {
            state.restore().addListener((observable, oldValue, saved) -> onRestoreChanged(saved));
        }
        form.setSchemaItems(state.schemas());
        applyRestore(state.restore().get());
        recent.refresh(state.restore().get() != null);
    }

    @Override
    public Task<Void> onNext(WizardState state) {
        ConnectionConfig config;
        String schema;
        try {
            config = form.buildConfig();
            schema = form.currentSchema();
        } catch (RuntimeException e) {
            return failedTask(e);
        }
        form.savePreferences();

        CancellationToken token = new CancellationToken();
        Task<Void> task = new Task<>() {
            @Override
            protected Void call() throws Exception {
                int threads = Math.min(8, Runtime.getRuntime().availableProcessors() * 2);
                SimpleConnectionPool pool = new SimpleConnectionPool(config::open, threads);
                try {
                    FxProgressAdapter adapter = new FxProgressAdapter(this::updateMessage,
                            progress -> updateProgress(progress, 1.0),
                            (level, message) -> {
                                if (level != LogLevel.DEBUG) {
                                    updateMessage(message);
                                }
                            });
                    SchemaModel model = new SchemaIntrospector(pool, threads)
                            .introspect(schema, adapter, token);
                    runOnFxThread(() -> {
                        state.config().set(config);
                        state.schema().set(schema);
                        state.model().set(model);
                        state.selection().set(restoredSelection(state, model));
                        state.plan().set(null);
                        state.drift().set(null);
                    });
                } finally {
                    pool.shutdown();
                }
                return null;
            }
        };
        task.setOnCancelled(event -> token.cancel());
        task.addEventHandler(WorkerStateEvent.WORKER_STATE_CANCELLED, event -> token.cancel());
        return task;
    }

    private static Selection restoredSelection(WizardState state, SchemaModel model) {
        return SchemaMapScreen.restoredSelection(state, model);
    }

    private void openPlan(Path path) {
        if (state == null) {
            form.showError("Cannot open plan: the screen is not ready yet");
            return;
        }
        try {
            if (PlanOpener.open(path, state, form::showError)) {
                applyRestore(state.restore().get());
            }
        } catch (RuntimeException e) {
            form.showError("Could not open plan: " + messageOf(e));
        }
    }

    private void onRestoreChanged(PlanFile saved) {
        if (saved == null) {
            appliedRestore = null;
            recent.clearRestore();
            form.clearResult();
            recent.refresh(false);
        } else {
            applyRestore(saved);
        }
    }

    private void applyRestore(PlanFile saved) {
        if (saved == null || saved == appliedRestore) {
            return;
        }
        appliedRestore = saved;
        form.applyRestore(saved);
        String serverName = saved.plan() == null ? null : saved.plan().serverName();
        recent.showRestore("Reopened " + Objects.toString(serverName, "project")
                + ": enter the password to reconnect");
        recent.refresh(true);
        Platform.runLater(() -> reconnect(saved, Objects.toString(serverName, "project")));
    }

    /** Asks for the password in a floating dialog, then connects and jumps to the Tool Map. */
    private void reconnect(PlanFile saved, String project) {
        if (state == null || state.restore().get() != saved) {
            return;
        }
        var owner = form.anchorNode().getScene() == null ? null : form.anchorNode().getScene().getWindow();
        var password = PasswordPrompt.ask(owner, project, form.describeTarget());
        if (password.isEmpty()) {
            return;
        }
        form.setPassword(password.get());
        Task<Void> task;
        try {
            task = onNext(state);
        } catch (RuntimeException e) {
            form.showError("Could not reconnect: " + messageOf(e));
            return;
        }
        state.setJumpAfterTask(2);
        state.requestedTask().set(task);
    }

    private void runProbe() {
        if (state == null) {
            form.showError("Connection failed: screen is not ready yet");
            return;
        }
        ConnectionConfig config;
        try {
            config = form.buildConfig();
        } catch (RuntimeException e) {
            invalidate();
            form.showError("Connection failed: " + messageOf(e));
            return;
        }
        ConnectionForm.Snapshot key = form.snapshot();
        long revision = form.passwordRevision();
        form.setProbing(true);
        invalidate();

        Task<ConnectionProbe.Result> task = new Task<>() {
            @Override
            protected ConnectionProbe.Result call() throws Exception {
                return ConnectionProbe.probe(config);
            }
        };
        task.setOnSucceeded(event -> {
            form.setProbing(false);
            if (key.equals(form.snapshot()) && revision == form.passwordRevision()) {
                applyProbeSuccess(task.getValue());
            }
        });
        task.setOnFailed(event -> {
            form.setProbing(false);
            if (key.equals(form.snapshot()) && revision == form.passwordRevision()) {
                Throwable error = task.getException();
                form.showError("Connection failed: " + (error == null ? "unknown error"
                        : messageOf(error)));
            }
        });
        task.setOnCancelled(event -> form.setProbing(false));
        state.executor().submit(task);
    }

    private void applyProbeSuccess(ConnectionProbe.Result result) {
        form.setSchemas(result.schemas());
        form.clearResult();
        form.showSuccess("Connection successful\nServer: "
                + Objects.toString(result.serverVersion(), "unknown") + "\nCurrent user: "
                + Objects.toString(result.currentUser(), "unknown"));
        if (result.hasWritePrivileges()) {
            form.showWarning("This role can write to: " + String.join(", ",
                    result.writableTables())
                    + ". A read-only database role is recommended for the generated server.");
        }
        validProperty.set(true);
        form.savePreferences();
    }

    private void invalidate() {
        validProperty.set(false);
        form.clearResult();
    }

    private static Task<Void> failedTask(RuntimeException error) {
        return new Task<>() {
            @Override
            protected Void call() {
                throw error;
            }
        };
    }

    private static void runOnFxThread(Runnable action) {
        if (Platform.isFxApplicationThread()) {
            action.run();
            return;
        }
        CountDownLatch latch = new CountDownLatch(1);
        Platform.runLater(() -> {
            try {
                action.run();
            } finally {
                latch.countDown();
            }
        });
        try {
            latch.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new CancellationException("Interrupted while updating the user interface");
        }
    }

    private static String messageOf(Throwable error) {
        Throwable current = error;
        while (current.getCause() != null && current.getMessage() == null) {
            current = current.getCause();
        }
        return current.getMessage() == null ? current.getClass().getSimpleName()
                : current.getMessage();
    }
}
