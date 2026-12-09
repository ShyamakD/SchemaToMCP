package com.schematomcp.gui.screens;

import com.schematomcp.history.HistoryEntry;
import com.schematomcp.history.HistoryStore;
import java.io.File;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;
import javafx.stage.FileChooser;

/**
 * Recent-projects section on the connect screen.
 *
 * <p>Lists remembered projects from the per-user history, marks plans whose file is gone as
 * unavailable and offers a chooser for arbitrary plan files. It also hosts the one-line notice
 * shown when a saved project has been reopened.</p>
 */
final class RecentProjectsView {

    private final HistoryStore history = HistoryStore.defaultStore();
    private final ListView<HistoryEntry> list = new ListView<>();
    private final Button openSelected = new Button("Open selected");
    private final Label restoreInfo = new Label();
    private final VBox root = new VBox(12);

    private Consumer<Path> openHandler = path -> {
    };
    private File lastFolder;

    RecentProjectsView() {
        build();
    }

    Node content() {
        return root;
    }

    void setOnOpen(Consumer<Path> handler) {
        this.openHandler = Objects.requireNonNull(handler, "handler");
    }

    /**
     * Reloads history and hides the section when there is nothing to show.
     *
     * @param restorePending whether a reopened project is waiting to be applied
     */
    void refresh(boolean restorePending) {
        List<HistoryEntry> entries;
        try {
            entries = history.load();
        } catch (RuntimeException ignored) {
            entries = List.of();
        }
        list.getItems().setAll(entries);
        boolean visible = !entries.isEmpty() || restorePending;
        root.setVisible(visible);
        root.setManaged(visible);
        openSelected.setDisable(selectedPlan() == null);
    }

    void showRestore(String text) {
        restoreInfo.setText(text);
        restoreInfo.setVisible(true);
        restoreInfo.setManaged(true);
    }

    void clearRestore() {
        restoreInfo.setText("");
        restoreInfo.setVisible(false);
        restoreInfo.setManaged(false);
    }

    private void build() {
        Label heading = new Label("Recent projects");
        heading.getStyleClass().add("section-title");
        root.getStyleClass().add("recent-section");
        restoreInfo.getStyleClass().add("restore-info");
        restoreInfo.setWrapText(true);
        clearRestore();
        list.setMaxHeight(140);
        list.setCellFactory(view -> cell());
        list.getSelectionModel().selectedItemProperty().addListener(
                (observable, oldValue, entry) -> openSelected.setDisable(selectedPlan() == null));
        list.setOnMouseClicked(event -> {
            if (event.getClickCount() == 2) {
                Path path = selectedPlan();
                if (path != null) {
                    openHandler.accept(path);
                }
            }
        });
        openSelected.getStyleClass().add("primary");
        openSelected.setDisable(true);
        openSelected.setOnAction(event -> {
            Path path = selectedPlan();
            if (path != null) {
                openHandler.accept(path);
            }
        });
        Button browse = new Button("Browse plan...");
        browse.getStyleClass().add("secondary");
        browse.setOnAction(event -> browse());
        root.getChildren().addAll(heading, restoreInfo, list, new HBox(12, openSelected, browse));
    }

    private ListCell<HistoryEntry> cell() {
        return new ListCell<>() {
            @Override
            protected void updateItem(HistoryEntry entry, boolean empty) {
                super.updateItem(entry, empty);
                if (empty || entry == null) {
                    setText(null);
                    setDisable(false);
                    getStyleClass().remove("recent-missing");
                    return;
                }
                setText(describe(entry));
                boolean missing = !history.planExists(entry);
                setDisable(missing);
                if (missing) {
                    getStyleClass().add("recent-missing");
                } else {
                    getStyleClass().remove("recent-missing");
                }
            }
        };
    }

    private Path selectedPlan() {
        HistoryEntry entry = list.getSelectionModel().getSelectedItem();
        if (entry == null || !history.planExists(entry)) {
            return null;
        }
        try {
            return Path.of(entry.planPath());
        } catch (InvalidPathException | NullPointerException e) {
            return null;
        }
    }

    private void browse() {
        FileChooser chooser = new FileChooser();
        chooser.setTitle("Open plan");
        chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("Plan file", "*.json"));
        if (lastFolder != null && lastFolder.isDirectory()) {
            chooser.setInitialDirectory(lastFolder);
        }
        File file = chooser.showOpenDialog(root.getScene() == null ? null : root.getScene().getWindow());
        if (file != null) {
            lastFolder = file.getParentFile();
            openHandler.accept(file.toPath());
        }
    }

    private static String describe(HistoryEntry entry) {
        String date = Objects.toString(entry.generatedAt(), "?");
        if (date.length() > 16) {
            date = date.substring(0, 16).replace('T', ' ');
        }
        return Objects.toString(entry.name(), "?") + "  "
                + Objects.toString(entry.schema(), "?") + " @ " + jdbcHostDb(entry.jdbcUrl())
                + "  " + date + "  " + entry.toolCount() + " tools";
    }

    private static String jdbcHostDb(String url) {
        if (url == null || url.isBlank()) {
            return "?";
        }
        int scheme = url.indexOf("://");
        if (scheme < 0) {
            return url;
        }
        int start = scheme + 3;
        int authorityEnd = start;
        while (authorityEnd < url.length() && "/?#".indexOf(url.charAt(authorityEnd)) < 0) {
            authorityEnd++;
        }
        String authority = url.substring(start, authorityEnd);
        int at = authority.lastIndexOf('@');
        if (at >= 0) {
            authority = authority.substring(at + 1);
        }
        int dbStart = authorityEnd;
        while (dbStart < url.length() && url.charAt(dbStart) == '/') {
            dbStart++;
        }
        int dbEnd = dbStart;
        while (dbEnd < url.length() && "/?#".indexOf(url.charAt(dbEnd)) < 0) {
            dbEnd++;
        }
        String database = url.substring(dbStart, dbEnd);
        return database.isEmpty() ? authority : authority + "/" + database;
    }
}
