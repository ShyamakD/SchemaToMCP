package com.schematomcp.gui.screens;

import com.schematomcp.model.ToolDef;
import com.schematomcp.model.ToolPlan;
import com.schematomcp.plan.ToolEdits;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.collections.ListChangeListener;
import javafx.geometry.Insets;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.SelectionMode;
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

    /** Receives selection and enabled-checkbox changes from the table. */
    public interface Listener {
        /** Called when the selected tool changes. */
        void toolSelected(ToolDef tool);

        /** Called when the user toggles a tool's enabled checkbox. */
        void enabledToggled(ToolDef tool, boolean enabled);

        /** Called when the user enables or disables a set of tools in one step. */
        default void bulkEnabled(Set<String> names, boolean enabled) {
        }

        /** Called when the user asks to enable only the named tools. */
        default void bulkOnly(Set<String> names) {
        }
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
    private final ToolBulkBar bulkBar = new ToolBulkBar();
    private final ToolEnabledHeader enabledHeader = new ToolEnabledHeader();
    private Listener listener = NOOP;
    private ToolPlan plan;
    private int selectedPlanIndex = -1;
    private boolean refreshing;

    /** Creates the tool table and filter. */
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
        wireBulkActions();
        getChildren().addAll(heading, filter, bulkBar, banner, table);
        VBox.setVgrow(table, Priority.ALWAYS);

        filter.setOnAction(event -> {
            if (!refreshing) {
                refreshRows(selectedPlanIndex);
                listener.toolSelected(selectedTool());
            }
        });
        table.getSelectionModel().selectedItemProperty().addListener((obs, oldValue, selected) -> {
            if (refreshing) {
                return;
            }
            selectedPlanIndex = indexOfPlan(selected);
            listener.toolSelected(selected);
        });
        table.getSelectionModel().getSelectedItems().addListener(
                (ListChangeListener<ToolDef>) change -> updateCounts());
    }

    /** Sets the callback listener. */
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
        Set<String> keepSelected = selectedToolNames();
        refreshing = true;
        try {
            rebuildFilter(previousFilter);
            refreshRows(preferredIndex);
            if (keepSelected.size() > 1) {
                for (int i = 0; i < table.getItems().size(); i++) {
                    if (keepSelected.contains(table.getItems().get(i).name())) {
                        table.getSelectionModel().select(i);
                    }
                }
            }
        } finally {
            refreshing = false;
        }
        updateBanner();
        updateCounts();
        listener.toolSelected(selectedTool());
    }

    /** Returns the plan index of the selected tool, or -1. */
    public int selectedPlanIndex() {
        return selectedPlanIndex;
    }

    /** Returns the selected tool, or null. */
    public ToolDef selectedTool() {
        if (plan == null || selectedPlanIndex < 0 || selectedPlanIndex >= plan.tools().size()) {
            return null;
        }
        return plan.tools().get(selectedPlanIndex);
    }

    /** Returns the names of the currently selected rows. */
    public Set<String> selectedToolNames() {
        LinkedHashSet<String> names = new LinkedHashSet<>();
        for (ToolDef tool : table.getSelectionModel().getSelectedItems()) {
            if (tool != null && tool.name() != null) {
                names.add(tool.name());
            }
        }
        return names;
    }

    /** Returns the names of the rows currently shown by the filter. */
    public List<String> visibleToolNames() {
        List<String> names = new ArrayList<>();
        for (ToolDef tool : table.getItems()) {
            if (tool != null && tool.name() != null) {
                names.add(tool.name());
            }
        }
        return names;
    }

    private void buildTable() {
        table.getSelectionModel().setSelectionMode(SelectionMode.MULTIPLE);
        TableColumn<ToolDef, Boolean> enabledColumn = enabledHeader.buildColumn(
                (tool, enabled) -> listener.enabledToggled(tool, enabled));
        TableColumn<ToolDef, String> nameColumn = column("Name", 190, t -> t.name());
        TableColumn<ToolDef, String> kindColumn = column("Kind", 110,
                t -> t.kind() == null ? "" : t.kind().name());
        TableColumn<ToolDef, String> tableColumn = column("Table", 120, ToolDef::table);
        TableColumn<ToolDef, String> paramsColumn = column("Params", 70,
                t -> String.valueOf(t.params().size()));
        table.getColumns().add(enabledColumn);
        table.getColumns().add(nameColumn);
        table.getColumns().add(kindColumn);
        table.getColumns().add(tableColumn);
        table.getColumns().add(paramsColumn);
        table.setPlaceholder(new Label("No tools planned."));
    }

    private static TableColumn<ToolDef, String> column(String title, int width,
            java.util.function.Function<ToolDef, String> value) {
        TableColumn<ToolDef, String> col = new TableColumn<>(title);
        col.setPrefWidth(width);
        col.setCellValueFactory(cell -> new ReadOnlyStringWrapper(value.apply(cell.getValue())));
        return col;
    }

    private void wireBulkActions() {
        enabledHeader.setAction(enabled -> listener.bulkEnabled(
                new LinkedHashSet<>(visibleToolNames()), enabled));
        bulkBar.setActions(new ToolBulkBar.Actions() {
            @Override
            public void selectAll() {
                table.getSelectionModel().selectAll();
            }

            @Override
            public void selectNone() {
                table.getSelectionModel().clearSelection();
            }

            @Override
            public void invert() {
                for (int i = 0; i < table.getItems().size(); i++) {
                    if (table.getSelectionModel().isSelected(i)) {
                        table.getSelectionModel().clearSelection(i);
                    } else {
                        table.getSelectionModel().select(i);
                    }
                }
            }

            @Override
            public void enableSelected(boolean enabled) {
                listener.bulkEnabled(selectedToolNames(), enabled);
            }

            @Override
            public void onlySelected() {
                listener.bulkOnly(selectedToolNames());
            }
        });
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
        filter.setValue(previousValue != null && items.contains(previousValue) ? previousValue : "All");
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
            table.getSelectionModel().clearSelection();
            table.getSelectionModel().select(row);
            selectedPlanIndex = indexOfPlan(items.get(row));
        } else {
            table.getSelectionModel().clearSelection();
        }
        updateCounts();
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

    private void updateCounts() {
        int total = plan == null ? 0 : plan.tools().size();
        int enabled = plan == null ? 0 : ToolEdits.enabledCount(plan);
        bulkBar.showCounts(table.getSelectionModel().getSelectedItems().size(), enabled, total);
        int visibleEnabled = 0;
        for (ToolDef tool : table.getItems()) {
            if (tool.enabled()) {
                visibleEnabled++;
            }
        }
        enabledHeader.refresh(visibleEnabled, table.getItems().size());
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
        return -1;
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
        return -1;
    }
}
