package com.schematomcp.gui.screens;

import com.schematomcp.model.ToolDef;
import com.schematomcp.model.ToolPlan;
import com.schematomcp.plan.ToolEdits;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.geometry.Insets;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.TableCell;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;

/**
 * Left-hand tool table and table filter for the Tool Map screen.
 *
 * <p>Displays every tool with an enabled checkbox and reports selection and checkbox changes to a
 * {@link Listener}. A red banner appears when more than 60 tools are enabled.</p>
 */
public final class ToolTableView extends VBox {

    /**
     * Receives selection and enabled-checkbox changes from the table.
     */
    public interface Listener {

        /**
         * Called when the selected tool changes.
         *
         * @param tool newly selected tool, or {@code null} when nothing is selected
         */
        void toolSelected(ToolDef tool);

        /**
         * Called when the user toggles a tool's enabled checkbox.
         *
         * @param tool    affected tool
         * @param enabled new enabled state
         */
        void enabledToggled(ToolDef tool, boolean enabled);
    }

    private static final Listener NOOP = new Listener() {
        @Override
        public void toolSelected(ToolDef tool) {
        }

        @Override
        public void enabledToggled(ToolDef tool, boolean enabled) {
        }
    };
    private final TableView<ToolDef> table = new TableView<>();
    private final ComboBox<String> filter = new ComboBox<>();
    private final Label banner = new Label();

    private Listener listener = NOOP;
    private ToolPlan plan;
    private int selectedPlanIndex = -1;
    private boolean refreshing;

    /**
     * Creates the tool table and filter.
     */
    public ToolTableView() {
        setSpacing(8);
        setPadding(new Insets(0, 8, 0, 0));
        setMinWidth(320);

        Label heading = new Label("Tools");
        heading.getStyleClass().add("section-title");
        filter.setPromptText("Filter by table");
        filter.setPrefWidth(Double.MAX_VALUE);

        banner.setWrapText(true);
        banner.setStyle("-fx-background-color: #fef2f2; -fx-border-color: #fecaca;"
                + " -fx-text-fill: #b42318; -fx-padding: 6; -fx-background-radius: 6;");
        banner.setVisible(false);
        banner.setManaged(false);

        buildTable();
        getChildren().addAll(heading, filter, banner, table);
        VBox.setVgrow(table, Priority.ALWAYS);

        filter.setOnAction(event -> {
            if (!refreshing) {
                refreshRows(selectedPlanIndex);
                listener.toolSelected(selectedTool());
            }
        });
        table.getSelectionModel().selectedItemProperty().addListener(
                (obs, oldValue, selected) -> {
                    if (refreshing) {
                        return;
                    }
                    selectedPlanIndex = indexOfPlan(selected);
                    listener.toolSelected(selected);
                });
    }

    /**
     * Sets the callback listener.
     *
     * @param listener listener, or {@code null} to clear
     */
    public void setListener(Listener listener) {
        this.listener = listener == null ? NOOP : listener;
    }

    /**
     * Displays a plan, preserving the current filter when possible.
     *
     * @param plan           plan to display, or {@code null} to clear the table
     * @param preferredIndex plan index to select when available
     */
    public void update(ToolPlan plan, int preferredIndex) {
        this.plan = plan;
        String previousFilter = filter.getValue();
        refreshing = true;
        try {
            rebuildFilter(previousFilter);
            refreshRows(preferredIndex);
        } finally {
            refreshing = false;
        }
        updateBanner();
        listener.toolSelected(selectedTool());
    }

    /**
     * Returns the plan index of the selected tool.
     *
     * @return plan index, or {@code -1} when nothing is selected
     */
    public int selectedPlanIndex() {
        return selectedPlanIndex;
    }

    /**
     * Returns the selected tool.
     *
     * @return selected tool, or {@code null} when nothing is selected
     */
    public ToolDef selectedTool() {
        if (plan == null || selectedPlanIndex < 0 || selectedPlanIndex >= plan.tools().size()) {
            return null;
        }
        return plan.tools().get(selectedPlanIndex);
    }

    private void buildTable() {
        TableColumn<ToolDef, Boolean> enabledColumn = new TableColumn<>("Enabled");
        enabledColumn.setPrefWidth(76);
        enabledColumn.setCellValueFactory(cell -> new SimpleBooleanProperty(cell.getValue().enabled()));
        enabledColumn.setCellFactory(column -> new TableCell<ToolDef, Boolean>() {
            private final CheckBox checkBox = new CheckBox();

            {
                checkBox.setOnAction(event -> {
                    int row = getIndex();
                    if (row < 0 || row >= getTableView().getItems().size()) {
                        return;
                    }
                    ToolDef tool = getTableView().getItems().get(row);
                    listener.enabledToggled(tool, checkBox.isSelected());
                });
            }

            @Override
            protected void updateItem(Boolean item, boolean empty) {
                super.updateItem(item, empty);
                if (empty || item == null) {
                    setGraphic(null);
                } else {
                    checkBox.setSelected(item);
                    setGraphic(checkBox);
                }
            }
        });

        TableColumn<ToolDef, String> nameColumn = new TableColumn<>("Name");
        nameColumn.setPrefWidth(190);
        nameColumn.setCellValueFactory(cell -> new ReadOnlyStringWrapper(cell.getValue().name()));

        TableColumn<ToolDef, String> kindColumn = new TableColumn<>("Kind");
        kindColumn.setPrefWidth(110);
        kindColumn.setCellValueFactory(cell -> new ReadOnlyStringWrapper(
                cell.getValue().kind() == null ? "" : cell.getValue().kind().name()));

        TableColumn<ToolDef, String> tableColumn = new TableColumn<>("Table");
        tableColumn.setPrefWidth(120);
        tableColumn.setCellValueFactory(cell -> new ReadOnlyStringWrapper(cell.getValue().table()));

        TableColumn<ToolDef, String> paramsColumn = new TableColumn<>("Params");
        paramsColumn.setPrefWidth(70);
        paramsColumn.setCellValueFactory(cell -> new ReadOnlyStringWrapper(
                String.valueOf(cell.getValue().params().size())));

        table.getColumns().add(enabledColumn);
        table.getColumns().add(nameColumn);
        table.getColumns().add(kindColumn);
        table.getColumns().add(tableColumn);
        table.getColumns().add(paramsColumn);
        table.setPlaceholder(new Label("No tools planned."));
    }

    private void rebuildFilter(String previousValue) {
        List<String> items = new ArrayList<>();
        items.add("All");
        if (plan != null) {
            TreeSet<String> tables = new TreeSet<>();
            for (ToolDef tool : plan.tools()) {
                if (tool.table() != null) {
                    tables.add(tool.table());
                }
            }
            items.addAll(tables);
        }
        filter.getItems().setAll(items);
        if (previousValue != null && items.contains(previousValue)) {
            filter.setValue(previousValue);
        } else {
            filter.setValue("All");
        }
    }

    private void refreshRows(int keepIndex) {
        List<ToolDef> items = filteredTools();
        table.getItems().setAll(items);
        selectedPlanIndex = -1;
        if (plan != null && !items.isEmpty()) {
            int row = -1;
            if (keepIndex >= 0 && keepIndex < plan.tools().size()) {
                row = indexOfItem(items, plan.tools().get(keepIndex));
            }
            if (row < 0) {
                row = 0;
            }
            table.getSelectionModel().select(row);
            selectedPlanIndex = indexOfPlan(items.get(row));
        } else {
            table.getSelectionModel().clearSelection();
        }
    }

    private List<ToolDef> filteredTools() {
        if (plan == null) {
            return List.of();
        }
        String selectedFilter = filter.getValue();
        if (selectedFilter == null || "All".equals(selectedFilter)) {
            return plan.tools();
        }
        List<ToolDef> filtered = new ArrayList<>();
        for (ToolDef tool : plan.tools()) {
            if (selectedFilter.equals(tool.table())) {
                filtered.add(tool);
            }
        }
        return filtered;
    }

    private void updateBanner() {
        int count = plan == null ? 0 : ToolEdits.enabledCount(plan);
        boolean overBudget = count > 60;
        banner.setText(count + " tools are enabled; more than 60 may be difficult for clients to use.");
        banner.setVisible(overBudget);
        banner.setManaged(overBudget);
    }

    private int indexOfPlan(ToolDef target) {
        if (target == null || plan == null) {
            return -1;
        }
        for (int i = 0; i < plan.tools().size(); i++) {
            if (plan.tools().get(i) == target) {
                return i;
            }
        }
        return plan.tools().indexOf(target);
    }

    private static int indexOfItem(List<ToolDef> items, ToolDef target) {
        if (target == null) {
            return -1;
        }
        for (int i = 0; i < items.size(); i++) {
            if (items.get(i) == target) {
                return i;
            }
        }
        return items.indexOf(target);
    }
}
