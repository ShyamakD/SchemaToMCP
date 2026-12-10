package com.schematomcp.gui.projects;

import com.schematomcp.history.HistoryEntry;
import com.schematomcp.history.HistoryStore;
import java.io.File;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.stage.FileChooser;
import javafx.stage.Window;

/**
 * Projects home screen shown at startup.
 *
 * <p>Lists the remembered projects from {@link HistoryStore}, offers New project and Import
 * plan, and hosts the right-hand {@link ProjectInspector}. Opening a project delegates to the
 * wizard shell through the supplied callback so this view never manipulates wizard state.</p>
 */
public final class ProjectsHome {

    private final HistoryStore history = HistoryStore.defaultStore();
    private final BooleanSupplier busy;
    private final Runnable newProject;
    private final Consumer<Path> openPlan;
    private final ProjectInspector inspector;
    private final ProjectActions actions;
    private final VBox list = new VBox(12);
    private final Label message = new Label();
    private final ScrollPane scroller = new ScrollPane(list);
    private final BorderPane root = new BorderPane();
    private File lastFolder;

    /**
     * Creates the home view.
     *
     * @param executor  executor for file manager and Trash operations
     * @param newProject callback that starts a fresh wizard project
     * @param openPlan  callback that opens a plan file in the wizard
     * @param busy      supplies whether a wizard task is currently running
     */
    public ProjectsHome(ExecutorService executor, Runnable newProject, Consumer<Path> openPlan,
                        BooleanSupplier busy) {
        this.newProject = newProject;
        this.openPlan = openPlan;
        this.busy = busy;
        this.inspector = new ProjectInspector(executor);
        this.actions = new ProjectActionsImpl(history, executor, openPlan, busy, inspector,
                this::refresh, this::showMessage, this::showError, this::owner);
        build();
    }

    /**
     * Returns the home view node.
     *
     * @return root node
     */
    public Node content() {
        return root;
    }

    /**
     * Reloads the project list from the history file and hides the details panel.
     */
    public void refresh() {
        inspector.hide();
        clearMessage();
        list.getChildren().clear();
        List<HistoryEntry> entries;
        try {
            entries = history.load();
        } catch (RuntimeException e) {
            showError("Could not read the project list: " + messageOf(e));
            entries = List.of();
        }
        if (entries.isEmpty()) {
            Label empty = new Label("No projects yet. Create one to generate your first MCP server.");
            empty.getStyleClass().add("projects-empty");
            empty.setWrapText(true);
            list.getChildren().add(empty);
            return;
        }
        for (HistoryEntry entry : entries) {
            list.getChildren().add(new ProjectCard(entry, history.planExists(entry), actions));
        }
    }

    private void build() {
        root.getStyleClass().add("projects-root");

        Label heading = new Label("Projects");
        heading.getStyleClass().add("screen-heading");
        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        Button create = new Button("New project");
        create.getStyleClass().add("primary");
        create.setOnAction(event -> {
            if (!busy.getAsBoolean()) {
                newProject.run();
            }
        });
        Button importPlan = new Button("Import plan...");
        importPlan.getStyleClass().add("secondary");
        importPlan.setOnAction(event -> importPlan());
        HBox toolbar = new HBox(10, heading, spacer, importPlan, create);
        toolbar.setAlignment(Pos.CENTER_LEFT);

        message.setWrapText(true);
        message.setVisible(false);
        message.setManaged(false);

        scroller.setFitToWidth(true);
        scroller.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        scroller.getStyleClass().add("projects-scroll");
        VBox.setVgrow(scroller, Priority.ALWAYS);

        VBox page = new VBox(14, toolbar, message, scroller);
        page.setPadding(new Insets(24, 28, 16, 28));
        root.setCenter(page);

        Node details = inspector.content();
        root.setRight(details);
        BorderPane.setMargin(details, new Insets(16, 24, 16, 0));
    }

    private void importPlan() {
        if (busy.getAsBoolean()) {
            showError("Wait for the current action to finish before importing a plan.");
            return;
        }
        FileChooser chooser = new FileChooser();
        chooser.setTitle("Import plan");
        chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("Plan file", "*.json"));
        if (lastFolder != null && lastFolder.isDirectory()) {
            chooser.setInitialDirectory(lastFolder);
        }
        File file = chooser.showOpenDialog(owner());
        if (file == null) {
            return;
        }
        lastFolder = file.getParentFile();
        openPlan.accept(file.toPath());
    }

    private Window owner() {
        return root.getScene() == null ? null : root.getScene().getWindow();
    }

    private void showMessage(String text) {
        message.getStyleClass().removeAll("hint", "projects-error");
        message.getStyleClass().add("hint");
        setMessage(text);
    }

    private void showError(String text) {
        message.getStyleClass().removeAll("hint", "projects-error");
        message.getStyleClass().add("projects-error");
        setMessage(text);
    }

    private void setMessage(String text) {
        boolean visible = text != null && !text.isBlank();
        message.setText(visible ? text : "");
        message.setVisible(visible);
        message.setManaged(visible);
    }

    private void clearMessage() {
        setMessage(null);
    }

    private static String messageOf(Throwable error) {
        Throwable current = error;
        while (current.getCause() != null && current.getCause() != current) {
            current = current.getCause();
        }
        String text = current.getMessage();
        return text == null || text.isBlank() ? current.getClass().getSimpleName() : text;
    }
}
