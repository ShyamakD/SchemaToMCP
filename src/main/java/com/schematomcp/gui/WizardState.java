package com.schematomcp.gui;

import com.schematomcp.core.GenerationResult;
import com.schematomcp.core.OutputOptions;
import com.schematomcp.core.PlanFile;
import com.schematomcp.db.ConnectionConfig;
import com.schematomcp.drift.DriftReport;
import com.schematomcp.model.SchemaModel;
import com.schematomcp.model.ToolPlan;
import com.schematomcp.plan.Selection;
import java.util.Objects;
import java.util.concurrent.ExecutorService;
import javafx.beans.property.BooleanProperty;
import javafx.beans.property.IntegerProperty;
import javafx.beans.property.ObjectProperty;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.beans.property.SimpleIntegerProperty;
import javafx.beans.property.SimpleObjectProperty;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;

/**
 * Shared mutable state for the wizard screens.
 *
 * <p>JavaFX properties are intended to be read and written on the FX application thread.
 * Background tasks running on {@link #executor()} must marshal state updates back to the FX
 * thread (for example with {@code Platform.runLater}).
 */
public final class WizardState {

    private final ExecutorService executor;
    private final ObjectProperty<ConnectionConfig> config = new SimpleObjectProperty<>();
    private final ObservableList<String> schemas = FXCollections.observableArrayList();
    private final ObjectProperty<String> schema = new SimpleObjectProperty<>();
    private final ObjectProperty<SchemaModel> model = new SimpleObjectProperty<>();
    private final ObjectProperty<Selection> selection = new SimpleObjectProperty<>();
    private final ObjectProperty<ToolPlan> plan = new SimpleObjectProperty<>();
    private final ObjectProperty<OutputOptions> output = new SimpleObjectProperty<>();
    private final ObjectProperty<GenerationResult> result = new SimpleObjectProperty<>();
    private final ObjectProperty<PlanFile> restore = new SimpleObjectProperty<>();
    private final ObjectProperty<DriftReport> drift = new SimpleObjectProperty<>();
    private final ObjectProperty<String> notice = new SimpleObjectProperty<>();
    private final ObjectProperty<javafx.concurrent.Task<Void>> requestedTask = new SimpleObjectProperty<>();
    private final BooleanProperty generating = new SimpleBooleanProperty(false);
    private final IntegerProperty liveRevision = new SimpleIntegerProperty(0);
    private final IntegerProperty regenerated = new SimpleIntegerProperty(0);
    private int jumpAfterTask = -1;

    /**
     * Creates a new wizard state backed by the given executor.
     *
     * @param executor executor for background work triggered by screens
     * @throws NullPointerException if {@code executor} is {@code null}
     */
    public WizardState(ExecutorService executor) {
        this.executor = Objects.requireNonNull(executor, "executor");
    }

    /**
     * Returns the shared executor for background work.
     *
     * @return the executor
     */
    public ExecutorService executor() {
        return executor;
    }

    /**
     * Returns the selected connection configuration.
     *
     * @return connection configuration property
     */
    public ObjectProperty<ConnectionConfig> config() {
        return config;
    }

    /**
     * Returns the schemas discovered for the current connection.
     *
     * @return observable schema list
     */
    public ObservableList<String> schemas() {
        return schemas;
    }

    /**
     * Returns the selected schema name.
     *
     * @return schema property
     */
    public ObjectProperty<String> schema() {
        return schema;
    }

    /**
     * Returns the introspected schema model.
     *
     * @return schema model property
     */
    public ObjectProperty<SchemaModel> model() {
        return model;
    }

    /**
     * Returns the current table/column selection.
     *
     * @return selection property
     */
    public ObjectProperty<Selection> selection() {
        return selection;
    }

    /**
     * Returns the planned tool definitions.
     *
     * @return tool plan property
     */
    public ObjectProperty<ToolPlan> plan() {
        return plan;
    }

    /**
     * Returns the output options for generation.
     *
     * @return output options property
     */
    public ObjectProperty<OutputOptions> output() {
        return output;
    }

    /**
     * Returns the result of the last successful generation run.
     *
     * @return generation result property, {@code null} before a successful run
     */
    public ObjectProperty<GenerationResult> result() {
        return result;
    }

    /**
     * Returns a background task a screen asks the window to run with its progress display.
     *
     * @return requested task property, {@code null} when nothing is requested
     */
    public ObjectProperty<javafx.concurrent.Task<Void>> requestedTask() {
        return requestedTask;
    }

    /**
     * Returns the step to show after the requested task succeeds, or -1 for the next step.
     *
     * @return step index or -1
     */
    public int jumpAfterTask() {
        return jumpAfterTask;
    }

    /**
     * Sets the step to show after the requested task succeeds.
     *
     * @param index step index, or -1 for the next step
     */
    public void setJumpAfterTask(int index) {
        this.jumpAfterTask = index;
    }

    /**
     * Returns the plan file being reopened, or {@code null} when starting fresh.
     *
     * @return restore property
     */
    public ObjectProperty<PlanFile> restore() {
        return restore;
    }

    /**
     * Returns the schema drift detected while reopening a project.
     *
     * @return drift report property, {@code null} when no drift check has run
     */
    public ObjectProperty<DriftReport> drift() {
        return drift;
    }

    /**
     * Returns a transient notice to show on the next relevant screen.
     *
     * @return notice property
     */
    public ObjectProperty<String> notice() {
        return notice;
    }

    /**
     * Reports whether a generation run is in progress.
     *
     * <p>Live schema monitoring pauses while this flag is set so it never plans or regenerates
     * on top of a running generation.</p>
     *
     * @return generating property
     */
    public BooleanProperty generating() {
        return generating;
    }

    /**
     * Increments whenever a live schema change has been applied to the shared state.
     *
     * <p>Screens that are currently visible listen to this counter and refresh themselves from
     * {@link #model()}, {@link #selection()}, {@link #plan()}, {@link #notice()} and
     * {@link #drift()}.</p>
     *
     * @return live revision counter property
     */
    public IntegerProperty liveRevision() {
        return liveRevision;
    }

    /**
     * Increments after a background regeneration triggered by a live schema change succeeds.
     *
     * <p>The Test screen listens to this counter and restarts a running server so its tools
     * reflect the updated sources.</p>
     *
     * @return regeneration counter property
     */
    public IntegerProperty regenerated() {
        return regenerated;
    }
}
