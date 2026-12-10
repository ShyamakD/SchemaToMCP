package com.schematomcp.gui.projects;

import com.schematomcp.history.HistoryEntry;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.MenuButton;
import javafx.scene.control.MenuItem;
import javafx.scene.control.SeparatorMenuItem;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;

/**
 * One project row on the projects home screen.
 */
final class ProjectCard extends HBox {

    /**
     * Creates a card for a history entry.
     *
     * @param entry      project to show
     * @param planExists whether the generated plan file still exists
     * @param actions    handlers for the card actions
     */
    ProjectCard(HistoryEntry entry, boolean planExists, ProjectActions actions) {
        getStyleClass().addAll("card", "project-card");
        setSpacing(18);
        setAlignment(Pos.CENTER_LEFT);
        setPadding(new Insets(16, 18, 16, 18));
        setMaxWidth(Double.MAX_VALUE);

        Label name = new Label(ProjectFormat.orUnknown(entry.label(), "Untitled project"));
        name.getStyleClass().add("project-card-title");
        Label status = new Label(planExists ? "Ready" : "Folder missing");
        status.getStyleClass().addAll("chip", planExists ? "chip-success" : "chip-warning");
        HBox titleRow = new HBox(10, name, status);
        titleRow.setAlignment(Pos.CENTER_LEFT);

        Label folder = new Label(ProjectFormat.orUnknown(entry.outputDir(), "(unknown folder)"));
        folder.getStyleClass().add("project-folder");
        folder.setWrapText(true);

        Label database = new Label(ProjectFormat.database(entry.jdbcUrl(), entry.schema()));
        database.getStyleClass().add("project-meta");
        database.setWrapText(true);

        String toolCount = entry.toolCount() + (entry.toolCount() == 1 ? " tool" : " tools");
        Label tools = new Label(toolCount);
        tools.getStyleClass().addAll("chip", "chip-neutral");
        Label generated = new Label("Generated " + RelativeTime.format(entry.generatedAt()));
        generated.getStyleClass().add("project-meta");
        HBox meta = new HBox(10, tools, generated);
        meta.setAlignment(Pos.CENTER_LEFT);

        VBox details = new VBox(4, titleRow, folder, database, meta);
        HBox.setHgrow(details, Priority.ALWAYS);

        Button open = new Button("Open");
        open.getStyleClass().add("primary");
        open.setDisable(!planExists);
        open.setOnAction(event -> actions.open(entry));

        Button inspect = new Button("Inspect");
        inspect.getStyleClass().add("secondary");
        inspect.setOnAction(event -> actions.inspect(entry));

        MenuItem rename = new MenuItem("Rename...");
        rename.setOnAction(event -> actions.rename(entry));
        MenuItem editConnection = new MenuItem("Edit connection...");
        editConnection.setOnAction(event -> actions.editConnection(entry));
        MenuItem showInFinder = new MenuItem("Show in Finder");
        showInFinder.setOnAction(event -> actions.showInFinder(entry));
        MenuItem remove = new MenuItem("Remove from list");
        remove.setOnAction(event -> actions.remove(entry));
        MenuItem delete = new MenuItem("Delete project...");
        delete.setOnAction(event -> actions.delete(entry));

        MenuButton more = new MenuButton("...");
        more.getStyleClass().add("project-menu");
        more.getItems().addAll(rename, editConnection, showInFinder,
                new SeparatorMenuItem(), remove, delete);

        HBox buttons = new HBox(8, open, inspect, more);
        buttons.setAlignment(Pos.CENTER_RIGHT);
        getChildren().addAll(details, buttons);
    }
}
