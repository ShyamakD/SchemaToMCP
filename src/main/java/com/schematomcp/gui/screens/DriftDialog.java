package com.schematomcp.gui.screens;

import com.schematomcp.drift.DriftReport;
import java.util.Objects;
import javafx.geometry.Insets;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.TextArea;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.Modality;
import javafx.stage.Window;

/**
 * Modal dialog listing the schema changes detected when a project is reopened.
 */
final class DriftDialog {

    private final Dialog<ButtonType> dialog = new Dialog<>();

    /**
     * Creates the dialog.
     *
     * @param owner  owner window, may be {@code null}
     * @param report drift report to display
     * @throws NullPointerException if {@code report} is {@code null}
     */
    DriftDialog(Window owner, DriftReport report) {
        Objects.requireNonNull(report, "report");
        if (owner != null) {
            dialog.initOwner(owner);
            dialog.initModality(Modality.WINDOW_MODAL);
        } else {
            dialog.initModality(Modality.APPLICATION_MODAL);
        }
        dialog.setTitle("Schema changes since last generation");
        dialog.setResizable(true);

        TextArea details = new TextArea(report.format());
        details.setEditable(false);
        details.setWrapText(false);
        details.getStyleClass().add("mono-area");
        details.setPrefRowCount(14);

        Label hint = new Label("Breaking changes are fixed by regenerating: tools that no longer "
                + "work are removed and new tables get tools. Generate with 'Overwrite' ticked to "
                + "update the project.");
        hint.setWrapText(true);

        VBox content = new VBox(10, details, hint);
        content.setPadding(new Insets(12));
        VBox.setVgrow(details, Priority.ALWAYS);

        ButtonType ok = new ButtonType("OK", ButtonBar.ButtonData.OK_DONE);
        dialog.getDialogPane().getButtonTypes().add(ok);
        dialog.getDialogPane().setContent(content);
        dialog.getDialogPane().setPrefSize(680, 440);
    }

    /**
     * Shows the dialog and waits for the user to close it.
     */
    void showAndWait() {
        dialog.showAndWait();
    }
}
