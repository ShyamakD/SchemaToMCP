package com.schematomcp.gui.screens;

import com.schematomcp.core.Stage;
import com.schematomcp.core.StageResult;
import java.util.ArrayList;
import java.util.List;
import javafx.geometry.Pos;
import javafx.scene.control.Label;
import javafx.scene.control.ProgressBar;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;

/**
 * Vertical list of the five generation stages with an overall progress bar.
 *
 * <p>All methods must be called on the JavaFX application thread.</p>
 */
public final class GenerationStagesView extends VBox {

    private final List<StageRow> rows = new ArrayList<>();
    private final ProgressBar overall = new ProgressBar(0);
    private int totalUnits;
    private int doneUnits;

    /**
     * Creates the stage list with one row per post-planning stage.
     */
    public GenerationStagesView() {
        super(12);
        Label heading = new Label("Generation stages");
        heading.getStyleClass().add("section-title");
        getChildren().add(heading);
        rows.add(new StageRow(Stage.ENHANCE, "Enhance"));
        rows.add(new StageRow(Stage.VALIDATE, "Validate"));
        rows.add(new StageRow(Stage.RENDER, "Render"));
        rows.add(new StageRow(Stage.COMPILE, "Compile"));
        rows.add(new StageRow(Stage.PUBLISH, "Publish"));
        getChildren().addAll(rows);
        overall.setMaxWidth(Double.MAX_VALUE);
        Label overallLabel = new Label("Overall");
        overallLabel.getStyleClass().add("field-label");
        HBox overallRow = new HBox(10, overallLabel, overall);
        overallRow.setAlignment(Pos.CENTER_LEFT);
        HBox.setHgrow(overall, Priority.ALWAYS);
        getChildren().add(overallRow);
    }

    /**
     * Resets every row and the overall bar to the pending state.
     */
    public void reset() {
        totalUnits = 0;
        doneUnits = 0;
        for (StageRow row : rows) {
            row.reset();
        }
        overall.setProgress(0);
    }

    /**
     * Marks a stage as running.
     *
     * @param stage      running stage
     * @param totalUnits expected units, or {@code 0} when unknown
     */
    public void stageStarted(Stage stage, int totalUnits) {
        this.totalUnits = Math.max(0, totalUnits);
        this.doneUnits = 0;
        StageRow row = rowFor(stage);
        if (row != null) {
            row.started(totalUnits);
        }
        updateOverall();
    }

    /**
     * Records one completed unit for the current stage.
     *
     * @param stage stage that completed a unit
     */
    public void unitCompleted(Stage stage) {
        doneUnits++;
        StageRow row = rowFor(stage);
        if (row != null) {
            row.progress(totalUnits <= 0 ? 0 : (double) doneUnits / (double) totalUnits);
        }
        updateOverall();
    }

    /**
     * Marks a stage as finished.
     *
     * @param stage  finished stage
     * @param result final result
     */
    public void stageFinished(Stage stage, StageResult result) {
        StageRow row = rowFor(stage);
        if (row != null) {
            row.finished(result);
        }
        updateOverall();
    }

    /**
     * Marks the first unfinished row for the given stage, or the first unfinished row when the
     * stage is {@code null}, as failed or cancelled.
     *
     * @param stage  stage to mark, or {@code null} for the first unfinished row
     * @param result failure or cancellation result
     */
    public void markUnfinished(Stage stage, StageResult result) {
        for (StageRow row : rows) {
            if (!row.isFinished() && (stage == null || row.stage() == stage)) {
                row.finished(result);
                break;
            }
        }
        updateOverall();
    }

    /**
     * Sets the overall progress to complete.
     */
    public void complete() {
        overall.setProgress(1);
    }

    private StageRow rowFor(Stage stage) {
        for (StageRow row : rows) {
            if (row.stage() == stage) {
                return row;
            }
        }
        return null;
    }

    private void updateOverall() {
        double sum = 0;
        for (StageRow row : rows) {
            sum += row.progress();
        }
        overall.setProgress(sum / rows.size());
    }
}
