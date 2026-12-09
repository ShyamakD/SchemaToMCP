package com.schematomcp.gui.screens;

import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.Separator;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.HBox;

/**
 * Bulk-selection and bulk-enable actions for the Tool Map table.
 *
 * <p>The bar exposes row-selection actions (select all, select none, invert) and enablement
 * actions that operate on the current selection. The owning view supplies the behaviour through
 * {@link Actions} and keeps the counts in sync via {@link #showCounts(int, int, int)}.</p>
 */
public final class ToolBulkBar extends HBox {

    /**
     * Callbacks invoked by the bulk-action buttons.
     */
    public interface Actions {

        /** Selects every row currently shown by the filter. */
        void selectAll();

        /** Clears the current row selection. */
        void selectNone();

        /** Flips the selection state of every visible row. */
        void invert();

        /**
         * Sets the enabled flag on the selected tools.
         *
         * @param enabled new enabled state
         */
        void enableSelected(boolean enabled);

        /** Enables the selected tools and disables every other tool. */
        void onlySelected();
    }

    private static final Actions NOOP = new Actions() {
        @Override
        public void selectAll() {
        }

        @Override
        public void selectNone() {
        }

        @Override
        public void invert() {
        }

        @Override
        public void enableSelected(boolean enabled) {
        }

        @Override
        public void onlySelected() {
        }
    };

    private final Button enableSelected = new Button("Enable selected");
    private final Button disableSelected = new Button("Disable selected");
    private final Button onlySelected = new Button("Only selected");
    private final Label counts = new Label();
    private Actions actions = NOOP;

    /**
     * Creates the bulk-action bar.
     */
    public ToolBulkBar() {
        Button selectAll = new Button("Select all");
        Button selectNone = new Button("Select none");
        Button invert = new Button("Invert");
        selectAll.getStyleClass().add("secondary");
        selectNone.getStyleClass().add("secondary");
        invert.getStyleClass().add("secondary");
        enableSelected.getStyleClass().add("secondary");
        disableSelected.getStyleClass().add("secondary");
        onlySelected.getStyleClass().add("secondary");

        onlySelected.setTooltip(new Tooltip(
                "Enables the selected tools and disables every other tool."));

        selectAll.setOnAction(event -> actions.selectAll());
        selectNone.setOnAction(event -> actions.selectNone());
        invert.setOnAction(event -> actions.invert());
        enableSelected.setOnAction(event -> actions.enableSelected(true));
        disableSelected.setOnAction(event -> actions.enableSelected(false));
        onlySelected.setOnAction(event -> actions.onlySelected());

        counts.getStyleClass().add("bulk-counts");
        showCounts(0, 0, 0);

        FlowPane flow = new FlowPane(12, 8,
                selectAll, selectNone, invert,
                new Separator(javafx.geometry.Orientation.VERTICAL),
                enableSelected, disableSelected, onlySelected,
                counts);
        flow.setAlignment(Pos.CENTER_LEFT);
        flow.setPrefWrapLength(900);
        HBox.setHgrow(flow, javafx.scene.layout.Priority.ALWAYS);
        getChildren().add(flow);
        getStyleClass().addAll("tool-bulk-bar", "toolbar");
    }

    /**
     * Sets the callback invoked by the buttons.
     *
     * @param actions callback, or {@code null} to disable actions
     */
    public void setActions(Actions actions) {
        this.actions = actions == null ? NOOP : actions;
    }

    /**
     * Updates the count label and enables selection-action buttons only when rows are selected.
     *
     * @param selected number of selected tools
     * @param enabled  number of enabled tools in the plan
     * @param total    total number of tools in the plan
     */
    public void showCounts(int selected, int enabled, int total) {
        counts.setText(selected + " selected, " + enabled + " of " + total + " enabled");
        boolean noneSelected = selected == 0;
        enableSelected.setDisable(noneSelected);
        disableSelected.setDisable(noneSelected);
        onlySelected.setDisable(noneSelected);
    }
}
