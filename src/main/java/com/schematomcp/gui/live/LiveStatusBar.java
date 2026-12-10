package com.schematomcp.gui.live;

import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.CheckBox;
import javafx.scene.control.Label;
import javafx.scene.control.ToggleButton;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.HBox;

/**
 * Compact live-monitoring controls for the window status bar.
 */
final class LiveStatusBar {

    private final HBox root = new HBox(8);
    private final ToggleButton live = new ToggleButton("Live");
    private final CheckBox autoRegenerate = new CheckBox("Auto-regenerate");
    private final Label status = new Label("Live: not connected");

    LiveStatusBar() {
        live.setSelected(true);
        autoRegenerate.setSelected(true);
        autoRegenerate.disableProperty().bind(live.selectedProperty().not());
        live.getStyleClass().add("secondary");
        status.getStyleClass().addAll("chip", "chip-neutral");
        live.setTooltip(new Tooltip(
                "Check the database every 5 seconds and update the schema and tools when it "
                        + "changes."));
        autoRegenerate.setTooltip(new Tooltip(
                "Regenerate the project automatically after a schema change. Tool names, "
                        + "descriptions and enabled flags are kept."));
        live.selectedProperty().addListener((obs, was, isNow) -> {
            if (!isNow) {
                status.setText("Live: not connected");
            }
        });
        root.setAlignment(Pos.CENTER_LEFT);
        root.getChildren().addAll(live, autoRegenerate, status);
    }

    Node node() {
        return root;
    }

    boolean live() {
        return live.isSelected();
    }

    boolean autoRegenerate() {
        return autoRegenerate.isSelected();
    }

    void showNotConnected() {
        status.setText("Live: not connected");
    }

    void showChecked(String time) {
        status.setText("Live: checked " + time);
    }

    void showChanged(String time) {
        status.setText("Live: database changed " + time);
    }

    void showRegenerating() {
        status.setText("Live: regenerating...");
    }

    void showUnreachable() {
        status.setText("Live: database unreachable");
    }
}
