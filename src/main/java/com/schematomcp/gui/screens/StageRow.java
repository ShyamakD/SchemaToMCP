package com.schematomcp.gui.screens;

import com.schematomcp.core.Stage;
import com.schematomcp.core.StageResult;
import java.time.Duration;
import java.util.Locale;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.Label;
import javafx.scene.control.ProgressBar;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;

/**
 * One row in the generation stage list: status icon, stage name, its own progress bar and the
 * elapsed time once the stage finishes.
 *
 * <p>All methods must be called on the JavaFX application thread.</p>
 */
public final class StageRow extends HBox {

    private static final String STATE_PENDING = "\u25CB pending";
    private static final String STATE_RUNNING = "\u25D4 running";
    private static final String STATE_DONE = "\u2714 done";
    private static final String STATE_FAILED = "\u2716 failed";
    private static final String STATE_SKIPPED = "\u2013 skipped";
    private static final String STATE_CANCELLED = "\u2298 cancelled";

    private final Stage stage;
    private final Label icon = new Label();
    private final ProgressBar bar = new ProgressBar(0);
    private final Label elapsed = new Label();

    private long startNanos;
    private boolean finished;
    private StageResult result;

    /**
     * Creates a pending row for the given stage.
     *
     * @param stage pipeline stage shown by this row
     * @param label display label for the stage
     */
    public StageRow(Stage stage, String label) {
        this.stage = stage;
        setSpacing(12);
        setAlignment(Pos.CENTER_LEFT);
        setPadding(new Insets(4, 0, 4, 0));

        icon.setMinWidth(90);
        icon.getStyleClass().add("stage-icon");
        Label name = new Label(label);
        name.setMinWidth(90);
        name.getStyleClass().add("stage-name");
        bar.setPrefWidth(220);
        HBox.setHgrow(bar, Priority.ALWAYS);
        bar.setMaxWidth(Double.MAX_VALUE);
        elapsed.setMinWidth(80);
        elapsed.setAlignment(Pos.CENTER_RIGHT);
        elapsed.getStyleClass().add("stage-elapsed");

        getChildren().addAll(icon, name, bar, elapsed);
        reset();
    }

    /**
     * Returns the pipeline stage shown by this row.
     *
     * @return the stage
     */
    public Stage stage() {
        return stage;
    }

    /**
     * Returns the final result, or {@code null} while the stage has not finished.
     *
     * @return the stage result or {@code null}
     */
    public StageResult result() {
        return result;
    }

    /**
     * Reports whether the stage has finished.
     *
     * @return {@code true} after {@link #finished(StageResult)} has been called
     */
    public boolean isFinished() {
        return finished;
    }

    /**
     * Returns the current progress between 0 and 1.
     *
     * @return progress value
     */
    public double progress() {
        return bar.getProgress();
    }

    /**
     * Resets the row to the pending state.
     */
    public void reset() {
        finished = false;
        result = null;
        startNanos = 0;
        icon.setText(STATE_PENDING);
        setStateChip("chip-neutral");
        bar.setProgress(0);
        elapsed.setText("");
    }

    /**
     * Marks the stage as running and records the start time.
     *
     * @param totalUnits expected units, used only to reset progress
     */
    public void started(int totalUnits) {
        finished = false;
        result = null;
        startNanos = System.nanoTime();
        icon.setText(STATE_RUNNING);
        setStateChip("chip-info");
        bar.setProgress(0);
        elapsed.setText("running");
    }

    /**
     * Updates the stage progress while it is running.
     *
     * @param fraction progress between 0 and 1
     */
    public void progress(double fraction) {
        if (finished) {
            return;
        }
        bar.setProgress(Math.max(0, Math.min(1, fraction)));
    }

    /**
     * Marks the stage as finished and displays the elapsed time.
     *
     * @param stageResult final result
     */
    public void finished(StageResult stageResult) {
        finished = true;
        result = stageResult == null ? StageResult.FAILED : stageResult;
        icon.setText(iconFor(result));
        setStateChip(switch (result) {
            case SUCCESS -> "chip-success";
            case FAILED -> "chip-danger";
            case CANCELLED -> "chip-warning";
            case SKIPPED -> "chip-neutral";
        });
        if (result == StageResult.SUCCESS || result == StageResult.SKIPPED) {
            bar.setProgress(1);
        }
        if (startNanos > 0) {
            elapsed.setText(formatDuration(Duration.ofNanos(System.nanoTime() - startNanos)));
        } else {
            elapsed.setText("");
        }
    }

    /**
     * Formats a duration as milliseconds or seconds.
     *
     * @param duration duration to format
     * @return short human-readable duration
     */
    static String formatDuration(Duration duration) {
        if (duration == null) {
            return "";
        }
        long millis = duration.toMillis();
        if (millis < 1000) {
            return millis + " ms";
        }
        return String.format(Locale.ROOT, "%.2f s", millis / 1000.0);
    }

    private static String iconFor(StageResult result) {
        return switch (result) {
            case SUCCESS -> STATE_DONE;
            case FAILED -> STATE_FAILED;
            case SKIPPED -> STATE_SKIPPED;
            case CANCELLED -> STATE_CANCELLED;
        };
    }

    private void setStateChip(String variant) {
        icon.getStyleClass().removeAll("chip", "chip-success", "chip-warning", "chip-danger",
                "chip-info", "chip-neutral");
        icon.getStyleClass().add("chip");
        icon.getStyleClass().add(variant);
    }
}
