package com.schematomcp.gui;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import javafx.geometry.Pos;
import javafx.scene.control.Label;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;

/**
 * Shows the current stage and completed stages of the wizard.
 */
public final class StepBar extends HBox {

    private static final String CHECK_MARK = "\u2713";
    private static final double CONNECTOR_WIDTH = 40;
    private static final double CONNECTOR_HEIGHT = 2;

    private final List<String> titles;
    private final List<Label> nodes = new ArrayList<>();
    private final List<Label> captions = new ArrayList<>();
    private final List<Region> connectors = new ArrayList<>();

    private int current;

    /**
     * Creates a step bar for the given titles in wizard order.
     *
     * @param titles step titles
     */
    public StepBar(List<String> titles) {
        this.titles = List.copyOf(Objects.requireNonNull(titles, "titles"));
        getStyleClass().add("stepper");
        setAlignment(Pos.CENTER_LEFT);
        rebuild();
    }

    /**
     * Marks the given step as current, earlier steps as done and later steps as pending.
     *
     * @param index zero-based index of the current step
     */
    public void setCurrent(int index) {
        int bounded = titles.isEmpty() ? 0 : Math.max(0, Math.min(index, titles.size() - 1));
        if (bounded == current && !getChildren().isEmpty()) {
            return;
        }
        current = bounded;
        rebuild();
    }

    private void rebuild() {
        getChildren().clear();
        nodes.clear();
        captions.clear();
        connectors.clear();

        for (int i = 0; i < titles.size(); i++) {
            if (i > 0) {
                Region connector = new Region();
                connector.getStyleClass().add("step-line");
                connector.setMinWidth(CONNECTOR_WIDTH);
                connector.setPrefWidth(CONNECTOR_WIDTH);
                connector.setMaxWidth(CONNECTOR_WIDTH);
                connector.setMinHeight(CONNECTOR_HEIGHT);
                connector.setPrefHeight(CONNECTOR_HEIGHT);
                connector.setMaxHeight(CONNECTOR_HEIGHT);
                HBox.setHgrow(connector, Priority.NEVER);
                connectors.add(connector);
                getChildren().add(connector);
            }

            Label node = new Label();
            node.getStyleClass().add("step-node");
            nodes.add(node);
            getChildren().add(node);

            Label caption = new Label(titles.get(i));
            caption.getStyleClass().add("step-caption");
            captions.add(caption);
            getChildren().add(caption);
        }
        updateStates();
    }

    private void updateStates() {
        for (int i = 0; i < nodes.size(); i++) {
            Label node = nodes.get(i);
            Label caption = captions.get(i);
            node.getStyleClass().removeAll("step-node-current", "step-node-done", "step-node-pending");
            caption.getStyleClass().remove("step-caption-current");
            if (i < current) {
                node.getStyleClass().add("step-node-done");
                node.setText(CHECK_MARK);
            } else if (i == current) {
                node.getStyleClass().add("step-node-current");
                node.setText(Integer.toString(i + 1));
                caption.getStyleClass().add("step-caption-current");
            } else {
                node.getStyleClass().add("step-node-pending");
                node.setText(Integer.toString(i + 1));
            }
        }
        for (int i = 0; i < connectors.size(); i++) {
            connectors.get(i).getStyleClass().remove("step-line-done");
            if (i < current) {
                connectors.get(i).getStyleClass().add("step-line-done");
            }
        }
    }
}
