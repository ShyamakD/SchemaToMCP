package com.schematomcp.gui.screens;

import com.schematomcp.drift.DriftReport;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.stage.Window;

/**
 * Banner shown above the Tool Map that reports restored edits and schema drift.
 */
final class DriftNotice {

    private final HBox bar = new HBox(8);
    private final Label label = new Label();
    private final Button showChanges = new Button("Show changes");
    private DriftReport drift;

    /**
     * Creates a hidden banner with a "Show changes" button for drift reports.
     */
    DriftNotice() {
        label.setWrapText(true);
        label.getStyleClass().addAll("chip", "chip-info");
        label.setMaxWidth(Double.MAX_VALUE);
        HBox.setHgrow(label, Priority.ALWAYS);
        showChanges.getStyleClass().add("secondary");
        showChanges.setVisible(false);
        showChanges.setManaged(false);
        showChanges.setOnAction(event -> showDialog());
        bar.setAlignment(Pos.CENTER_LEFT);
        bar.getChildren().addAll(label, showChanges);
        bar.setVisible(false);
        bar.setManaged(false);
    }

    /**
     * Returns the banner node to place above the screen content.
     *
     * @return banner container
     */
    HBox node() {
        return bar;
    }

    /**
     * Updates the banner text, visibility and drift styling.
     *
     * @param message restored-edits summary, may be {@code null}
     * @param drift   drift report, may be {@code null}
     */
    void show(String message, DriftReport drift) {
        this.drift = drift;
        boolean hasDrift = drift != null && drift.hasDrift();
        boolean hasMessage = message != null && !message.isBlank();
        boolean visible = hasMessage || hasDrift;
        label.setText(hasMessage ? message : "");
        showChanges.setVisible(hasDrift);
        showChanges.setManaged(hasDrift);
        bar.setVisible(visible);
        bar.setManaged(visible);
        bar.getStyleClass().remove("drift-breaking");
        if (drift != null && !drift.breaking().isEmpty()) {
            bar.getStyleClass().add("drift-breaking");
        }
    }

    private void showDialog() {
        if (drift == null || !drift.hasDrift()) {
            return;
        }
        Window owner = bar.getScene() == null ? null : bar.getScene().getWindow();
        new DriftDialog(owner, drift).showAndWait();
    }
}
