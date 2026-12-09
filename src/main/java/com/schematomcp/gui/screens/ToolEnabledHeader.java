package com.schematomcp.gui.screens;

import com.schematomcp.model.ToolDef;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.scene.control.CheckBox;
import javafx.scene.control.TableCell;
import javafx.scene.control.TableColumn;
import javafx.scene.control.Tooltip;

/**
 * Tri-state-like header control for the Enabled table column.
 *
 * <p>The checkbox reflects whether the currently visible tools are all enabled, none enabled, or
 * mixed. Clicking it asks the owner to enable or disable every visible tool in one step.</p>
 */
public final class ToolEnabledHeader {

    /** Callback invoked when the user requests a bulk enable/disable. */
    public interface Action {
        /**
         * Applies the requested enabled state to all visible tools.
         *
         * @param enabled new enabled state
         */
        void apply(boolean enabled);
    }

    /** Callback invoked when a single row checkbox is toggled. */
    public interface ToggleAction {
        /**
         * Applies a single-tool enabled change.
         *
         * @param tool    affected tool
         * @param enabled new enabled state
         */
        void toggled(ToolDef tool, boolean enabled);
    }

    private final CheckBox box = new CheckBox();
    private Action action = enabled -> { };
    private boolean updating;
    private boolean mixed;

    /** Creates the header checkbox. */
    public ToolEnabledHeader() {
        box.setAllowIndeterminate(false);
        box.setTooltip(new Tooltip("Enable or disable all visible tools"));
        box.setOnAction(event -> {
            if (updating) {
                return;
            }
            action.apply(mixed || box.isSelected());
        });
    }

    /**
     * Sets the callback invoked on user action.
     *
     * @param action callback, or {@code null} to disable actions
     */
    public void setAction(Action action) {
        this.action = action == null ? enabled -> { } : action;
    }

    /**
     * Refreshes the visual state to match the visible tools.
     *
     * @param enabledVisible number of enabled tools among the visible rows
     * @param visibleTotal   number of visible rows
     */
    public void refresh(int enabledVisible, int visibleTotal) {
        updating = true;
        try {
            mixed = enabledVisible > 0 && enabledVisible < visibleTotal;
            box.setIndeterminate(mixed);
            box.setSelected(visibleTotal > 0 && enabledVisible == visibleTotal);
            box.setDisable(visibleTotal == 0);
        } finally {
            updating = false;
        }
    }

    /**
     * Builds the Enabled table column with a per-row checkbox and this header control.
     *
     * @param toggle callback for per-row toggles
     * @return configured table column
     */
    public TableColumn<ToolDef, Boolean> buildColumn(ToggleAction toggle) {
        ToggleAction safeToggle = toggle == null ? (tool, enabled) -> { } : toggle;
        TableColumn<ToolDef, Boolean> column = new TableColumn<>("Enabled");
        column.setPrefWidth(96);
        column.setSortable(false);
        column.setGraphic(box);
        column.setCellValueFactory(cell -> new SimpleBooleanProperty(cell.getValue().enabled()));
        column.setCellFactory(c -> new TableCell<ToolDef, Boolean>() {
            private final CheckBox rowBox = new CheckBox();
            {
                rowBox.setOnAction(event -> {
                    int row = getIndex();
                    if (row < 0 || row >= getTableView().getItems().size()) {
                        return;
                    }
                    safeToggle.toggled(getTableView().getItems().get(row), rowBox.isSelected());
                });
            }

            @Override
            protected void updateItem(Boolean item, boolean empty) {
                super.updateItem(item, empty);
                if (empty || item == null) {
                    setGraphic(null);
                } else {
                    rowBox.setSelected(item);
                    setGraphic(rowBox);
                }
            }
        });
        return column;
    }
}
