package com.schematomcp.gui.screens;

import com.schematomcp.gui.WizardScreen;
import com.schematomcp.gui.WizardState;
import com.schematomcp.gui.diagram.ErDiagramBuilder;
import com.schematomcp.gui.diagram.MermaidView;
import com.schematomcp.model.ColumnInfo;
import com.schematomcp.model.ForeignKeyInfo;
import com.schematomcp.model.IndexInfo;
import com.schematomcp.model.SchemaModel;
import com.schematomcp.model.TableInfo;
import com.schematomcp.model.UniqueConstraintInfo;
import com.schematomcp.plan.PlannerOptions;
import com.schematomcp.plan.Selection;
import com.schematomcp.plan.TableSelection;
import com.schematomcp.plan.ToolPlanner;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import javafx.animation.PauseTransition;
import javafx.application.Platform;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.beans.value.ObservableBooleanValue;
import javafx.concurrent.Task;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBoxTreeItem;
import javafx.scene.control.Label;
import javafx.scene.control.SplitPane;
import javafx.scene.control.TextField;
import javafx.scene.control.TreeItem;
import javafx.scene.control.TreeView;
import javafx.scene.control.cell.CheckBoxTreeCell;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.util.Duration;

/**
 * Schema selection and ER-diagram screen.
 *
 * <p>Shows tables and columns as a checkbox tree and renders a live Mermaid ER diagram for the
 * current exposure/visibility selection.
 */
public final class SchemaMapScreen implements WizardScreen {

    private final BorderPane root = new BorderPane();
    private final TextField searchField = new TextField();
    private final TreeView<String> treeView = new TreeView<>();
    private final MermaidView mermaidView = new MermaidView();
    private final SimpleBooleanProperty valid = new SimpleBooleanProperty(false);
    private final PauseTransition debounce = new PauseTransition(Duration.millis(300));

    private SchemaModel currentModel;
    private Selection currentSelection;
    private boolean refreshing;

    /**
     * Creates the screen.
     */
    public SchemaMapScreen() {
        SplitPane splitPane = new SplitPane(buildLeft(), buildRight());
        splitPane.setDividerPositions(0.30);
        root.setCenter(splitPane);
        debounce.setOnFinished(event -> renderDiagram());
        searchField.textProperty().addListener((obs, oldValue, newValue) -> rebuildTree());
        mermaidView.setOnEntityClicked(this::selectTableInTree);
    }

    @Override
    public String title() {
        return "Schema Map";
    }

    @Override
    public Node content() {
        return root;
    }

    @Override
    public ObservableBooleanValue valid() {
        return valid;
    }

    @Override
    public void onEnter(WizardState state) {
        SchemaModel model = state.model().get();
        if (model == null) {
            currentModel = null;
            currentSelection = null;
            treeView.setRoot(null);
            valid.set(false);
            mermaidView.render("erDiagram");
            return;
        }
        boolean modelChanged = currentModel != model;
        currentModel = model;
        Selection stateSelection = state.selection().get();
        if (stateSelection == null) {
            stateSelection = restoredSelection(state, model);
            state.selection().set(stateSelection);
        }
        currentSelection = stateSelection;
        if (modelChanged || treeView.getRoot() == null) {
            rebuildTree();
        } else {
            updateValidity();
            renderDiagram();
        }
    }

    @Override
    public Task<Void> onNext(WizardState state) {
        SchemaModel model = currentModel;
        Selection selection = buildSelectionFromTree();
        if (model == null) {
            return null;
        }
        currentSelection = selection;
        String serverBase = deriveServerNameBase(state, model);
        PlannerOptions options = new PlannerOptions(serverBase + "-mcp",
                sanitizePackageSegment(serverBase) + "mcp");
        return new Task<Void>() {
            @Override
            protected Void call() {
                updateMessage("Planning tools...");
                updateProgress(0, 1);
                var plan = ToolPlanner.plan(model, selection, options);
                updateProgress(1, 1);
                Platform.runLater(() -> {
                    state.selection().set(selection);
                    state.plan().set(plan);
                });
                return null;
            }
        };
    }

    private Node buildLeft() {
        Label heading = new Label("Tables and columns");
        heading.getStyleClass().add("section-title");
        searchField.setPromptText("Search tables or columns");
        Button selectAll = new Button("Select all");
        Button selectNone = new Button("Select none");
        selectAll.getStyleClass().add("secondary");
        selectNone.getStyleClass().add("secondary");
        selectAll.setOnAction(event -> setAllTables(true));
        selectNone.setOnAction(event -> setAllTables(false));
        HBox actions = new HBox(12, selectAll, selectNone);
        actions.setAlignment(Pos.CENTER_LEFT);

        treeView.setShowRoot(false);
        treeView.setCellFactory(CheckBoxTreeCell.forTreeView());

        VBox box = new VBox(12, heading, searchField, actions, treeView);
        box.setPadding(new Insets(0, 8, 0, 0));
        VBox.setVgrow(treeView, Priority.ALWAYS);
        box.setMinWidth(280);
        box.setPrefWidth(340);
        return box;
    }

    private Node buildRight() {
        Label heading = new Label("ER diagram");
        heading.getStyleClass().add("section-title");
        Button zoomIn = new Button("Zoom in");
        Button zoomOut = new Button("Zoom out");
        Button fit = new Button("Fit");
        zoomIn.getStyleClass().add("secondary");
        zoomOut.getStyleClass().add("secondary");
        fit.getStyleClass().add("secondary");
        zoomIn.setOnAction(event -> mermaidView.zoomIn());
        zoomOut.setOnAction(event -> mermaidView.zoomOut());
        fit.setOnAction(event -> mermaidView.fit());
        HBox controls = new HBox(12, zoomIn, zoomOut, fit);
        controls.setAlignment(Pos.CENTER_LEFT);

        BorderPane pane = new BorderPane();
        pane.setTop(new VBox(12, heading, controls));
        BorderPane.setMargin(pane.getTop(), new Insets(0, 0, 8, 0));
        pane.setCenter(mermaidView);
        return pane;
    }

    private void rebuildTree() {
        SchemaModel model = currentModel;
        if (model == null) {
            treeView.setRoot(null);
            valid.set(false);
            return;
        }
        refreshing = true;
        Selection selection = effectiveSelection();
        String filter = searchField.getText() == null ? ""
                : searchField.getText().trim().toLowerCase(Locale.ROOT);

        CheckBoxTreeItem<String> rootItem = new CheckBoxTreeItem<>("schema");
        rootItem.setExpanded(true);
        for (TableInfo table : model.tables()) {
            if (!matchesFilter(table, filter)) {
                continue;
            }
            TableSelection tableSelection = selection.forTable(table.name());
            Set<String> hidden = tableSelection.hiddenColumns();
            CheckBoxTreeItem<String> tableItem = new CheckBoxTreeItem<>(table.name());
            tableItem.setIndependent(true);
            tableItem.setExpanded(!filter.isEmpty());
            tableItem.setSelected(tableSelection.exposed());

            for (ColumnInfo column : table.columns()) {
                if (!columnMatches(table, column, filter)) {
                    continue;
                }
                String label = columnLabel(model, table, column, hidden);
                CheckBoxTreeItem<String> columnItem = new CheckBoxTreeItem<>(label);
                columnItem.setIndependent(true);
                columnItem.setSelected(!hidden.contains(column.name()));
                columnItem.selectedProperty().addListener((obs, was, isNow) -> onTreeChanged());
                tableItem.getChildren().add(columnItem);
            }
            tableItem.selectedProperty().addListener((obs, was, isNow) -> onTreeChanged());
            rootItem.getChildren().add(tableItem);
        }
        treeView.setRoot(rootItem);
        refreshing = false;
        updateValidity();
        scheduleRender();
    }

    private void onTreeChanged() {
        if (refreshing) {
            return;
        }
        updateValidity();
        scheduleRender();
    }

    private void scheduleRender() {
        debounce.stop();
        debounce.playFromStart();
    }

    private void updateValidity() {
        boolean hasExposed = false;
        TreeItem<String> rootItem = treeView.getRoot();
        if (rootItem != null) {
            for (TreeItem<String> tableItem : rootItem.getChildren()) {
                if (tableItem instanceof CheckBoxTreeItem<?> check && check.isSelected()) {
                    hasExposed = true;
                    break;
                }
            }
        } else if (currentModel != null) {
            Selection selection = effectiveSelection();
            for (TableInfo table : currentModel.tables()) {
                if (selection.isExposed(table.name())) {
                    hasExposed = true;
                    break;
                }
            }
        }
        valid.set(hasExposed);
    }

    private void setAllTables(boolean exposed) {
        SchemaModel model = currentModel;
        if (model == null) {
            return;
        }
        Selection existing = effectiveSelection();
        Map<String, TableSelection> updated = new LinkedHashMap<>();
        for (TableInfo table : model.tables()) {
            TableSelection old = existing.forTable(table.name());
            updated.put(table.name(), new TableSelection(exposed, old.hiddenColumns(), old.extraFilterColumns()));
        }
        currentSelection = new Selection(model.schemaName(), updated);
        rebuildTree();
    }

    private void renderDiagram() {
        SchemaModel model = currentModel;
        if (model == null) {
            mermaidView.render("erDiagram");
            return;
        }
        Selection selection = buildSelectionFromTree();
        currentSelection = selection;
        mermaidView.render(ErDiagramBuilder.build(model, selection));
    }

    private Selection buildSelectionFromTree() {
        SchemaModel model = currentModel;
        if (model == null) {
            return new Selection(null, Map.of());
        }
        Selection existing = effectiveSelection();
        Map<String, TableSelection> tables = new LinkedHashMap<>();
        Set<String> seenTables = new HashSet<>();

        TreeItem<String> rootItem = treeView.getRoot();
        if (rootItem != null) {
            for (TreeItem<String> tableItem : rootItem.getChildren()) {
                String tableName = tableItem.getValue();
                seenTables.add(tableName);
                boolean exposed = tableItem instanceof CheckBoxTreeItem<?> check && check.isSelected();
                Set<String> hidden = new LinkedHashSet<>();
                TableInfo table = findTable(model, tableName);
                if (table != null) {
                    Map<String, Boolean> visibleByColumn = new LinkedHashMap<>();
                    for (TreeItem<String> columnItem : tableItem.getChildren()) {
                        String columnName = columnNameFromLabel(columnItem.getValue());
                        boolean visible = columnItem instanceof CheckBoxTreeItem<?> c && c.isSelected();
                        visibleByColumn.put(columnName, visible);
                    }
                    for (ColumnInfo column : table.columns()) {
                        Boolean visible = visibleByColumn.get(column.name());
                        if (Boolean.FALSE.equals(visible)) {
                            hidden.add(column.name());
                        } else if (visible == null && existing.hidden(table.name()).contains(column.name())) {
                            hidden.add(column.name());
                        }
                    }
                }
                Set<String> extraFilters = existing.forTable(tableName).extraFilterColumns();
                tables.put(tableName, new TableSelection(exposed, hidden, extraFilters));
            }
        }

        for (TableInfo table : model.tables()) {
            if (!seenTables.contains(table.name())) {
                tables.put(table.name(), existing.forTable(table.name()));
            }
        }
        return new Selection(model.schemaName(), tables);
    }

    private Selection effectiveSelection() {
        if (currentSelection != null) {
            return currentSelection;
        }
        return currentModel == null ? new Selection(null, Map.of()) : Selection.defaults(currentModel);
    }

    static Selection restoredSelection(WizardState state, SchemaModel model) {
        var restore = state.restore().get();
        if (restore == null || restore.selection() == null) {
            return Selection.defaults(model);
        }
        String connected = state.schema().get() == null ? model.schemaName() : state.schema().get();
        if (restore.schema() == null || !restore.schema().equals(connected)) {
            return Selection.defaults(model);
        }
        Selection restored = RestoreSelection.applied(restore.selection(), model);
        return restored == null ? Selection.defaults(model) : restored;
    }

    private static boolean matchesFilter(TableInfo table, String filter) {
        if (filter.isEmpty()) {
            return true;
        }
        if (containsIgnoreCase(table.name(), filter)) {
            return true;
        }
        for (ColumnInfo column : table.columns()) {
            if (containsIgnoreCase(column.name(), filter)) {
                return true;
            }
        }
        return false;
    }

    private static boolean columnMatches(TableInfo table, ColumnInfo column, String filter) {
        if (filter.isEmpty()) {
            return true;
        }
        if (containsIgnoreCase(table.name(), filter)) {
            return true;
        }
        return containsIgnoreCase(column.name(), filter);
    }

    private static boolean containsIgnoreCase(String value, String needleLower) {
        return value != null && value.toLowerCase(Locale.ROOT).contains(needleLower);
    }

    private static String columnLabel(SchemaModel model, TableInfo table, ColumnInfo column,
                                      Set<String> hiddenColumns) {
        List<String> badges = new ArrayList<>();
        if (table.primaryKey().contains(column.name())) {
            badges.add("PK");
        }
        if (isForeignKeyColumn(model, table, column.name())) {
            badges.add("FK");
        }
        if (isUniqueColumn(table, column.name())) {
            badges.add("UNIQUE");
        }
        if (isIndexedColumn(table, column.name())) {
            badges.add("IDX");
        }
        if (hiddenColumns.contains(column.name())) {
            badges.add("HIDDEN");
        }
        StringBuilder label = new StringBuilder();
        label.append(column.name() == null ? "" : column.name());
        if (column.pgType() != null && !column.pgType().isBlank()) {
            label.append(" : ").append(column.pgType());
        }
        for (String badge : badges) {
            label.append(" [").append(badge).append(']');
        }
        return label.toString();
    }

    private static String columnNameFromLabel(String label) {
        if (label == null) {
            return "";
        }
        int sep = label.indexOf(" : ");
        int bracket = label.indexOf(" [");
        int end = label.length();
        if (sep >= 0) {
            end = sep;
        }
        if (bracket >= 0 && bracket < end) {
            end = bracket;
        }
        return label.substring(0, end).trim();
    }

    private static boolean isForeignKeyColumn(SchemaModel model, TableInfo table, String column) {
        for (ForeignKeyInfo fk : model.foreignKeys()) {
            if (table.name().equals(fk.fromTable()) && fk.fromColumns().contains(column)) {
                return true;
            }
        }
        return false;
    }

    private static boolean isUniqueColumn(TableInfo table, String column) {
        for (UniqueConstraintInfo unique : table.uniqueConstraints()) {
            if (unique.columns().size() == 1 && column.equals(unique.columns().get(0))) {
                return true;
            }
        }
        for (IndexInfo index : table.indexes()) {
            if (index.unique() && index.columns().size() == 1 && column.equals(index.columns().get(0))) {
                return true;
            }
        }
        return false;
    }

    private static boolean isIndexedColumn(TableInfo table, String column) {
        for (IndexInfo index : table.indexes()) {
            if (!index.columns().isEmpty() && column.equals(index.columns().get(0))) {
                return true;
            }
        }
        return false;
    }

    private static TableInfo findTable(SchemaModel model, String tableName) {
        for (TableInfo table : model.tables()) {
            if (table.name().equals(tableName)) {
                return table;
            }
        }
        return null;
    }

    private static String deriveServerNameBase(WizardState state, SchemaModel model) {
        String schema = state.schema().get();
        if (schema != null && !schema.isBlank() && !"public".equalsIgnoreCase(schema)) {
            return schema;
        }
        // SPEC requires serverName derived from the database name as <db>-mcp.
        // ConnectionConfig does not expose database name; fall back to schema or "database".
        if (state.config().get() != null) {
            String cfg = state.config().get().toString();
            String db = extractDatabaseName(cfg);
            if (db != null && !db.isBlank()) {
                return db;
            }
        }
        if (schema != null && !schema.isBlank()) {
            return schema;
        }
        return "database";
    }

    private static String extractDatabaseName(String configText) {
        if (configText == null) {
            return null;
        }
        int marker = configText.indexOf("jdbc:postgresql://");
        if (marker < 0) {
            return null;
        }
        String url = configText.substring(marker);
        int quote = url.indexOf('\'');
        if (quote >= 0) {
            url = url.substring(0, quote);
        }
        int q = url.indexOf('?');
        if (q >= 0) {
            url = url.substring(0, q);
        }
        int slash = url.lastIndexOf('/');
        if (slash < 0 || slash + 1 >= url.length()) {
            return null;
        }
        return url.substring(slash + 1);
    }

    private void selectTableInTree(String entityName) {
        if (entityName == null || entityName.isBlank()) {
            return;
        }
        String needle = entityName.trim();
        TreeItem<String> rootItem = treeView.getRoot();
        if (rootItem == null) {
            return;
        }
        for (TreeItem<String> tableItem : rootItem.getChildren()) {
            String tableName = tableItem.getValue();
            if (needle.equalsIgnoreCase(tableName)) {
                treeView.getSelectionModel().select(tableItem);
                int row = treeView.getRow(tableItem);
                if (row >= 0) {
                    treeView.scrollTo(row);
                }
                return;
            }
        }
    }

    private static String sanitizePackageSegment(String value) {
        if (value == null || value.isBlank()) {
            return "db";
        }
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < value.length(); i++) {
            char c = Character.toLowerCase(value.charAt(i));
            if ((c >= 'a' && c <= 'z') || (c >= '0' && c <= '9')) {
                out.append(c);
            }
        }
        if (out.length() == 0) {
            return "db";
        }
        if (Character.isDigit(out.charAt(0))) {
            out.insert(0, 'd');
        }
        return out.toString();
    }
}
