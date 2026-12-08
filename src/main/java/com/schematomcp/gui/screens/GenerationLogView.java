package com.schematomcp.gui.screens;

import com.schematomcp.core.LogLevel;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;

/**
 * Coloured, auto-scrolling log list capped at 5,000 lines.
 *
 * <p>Messages are coloured by {@link LogLevel}. All methods must be called on the JavaFX
 * application thread.</p>
 */
public final class GenerationLogView extends VBox {

    private static final int MAX_LINES = 5000;

    private final ObservableList<LogEntry> entries = FXCollections.observableArrayList();
    private final ListView<LogEntry> list = new ListView<>();

    /**
     * Creates the log list.
     */
    public GenerationLogView() {
        super(6);
        Label heading = new Label("Log");
        heading.getStyleClass().add("section-title");
        list.setItems(entries);
        list.setCellFactory(view -> new LogCell());
        VBox.setVgrow(list, Priority.ALWAYS);
        getChildren().addAll(heading, list);
    }

    /**
     * Appends one line and removes the oldest lines beyond the cap.
     *
     * @param level   message severity
     * @param message message text
     */
    public void append(LogLevel level, String message) {
        entries.add(new LogEntry(level == null ? LogLevel.INFO : level,
                message == null ? "" : message));
        while (entries.size() > MAX_LINES) {
            entries.remove(0);
        }
        list.scrollTo(entries.size() - 1);
    }

    /**
     * Removes every log line.
     */
    public void clear() {
        entries.clear();
    }

    private record LogEntry(LogLevel level, String message) {
    }

    private static final class LogCell extends ListCell<LogEntry> {

        @Override
        protected void updateItem(LogEntry item, boolean empty) {
            super.updateItem(item, empty);
            if (empty || item == null) {
                setText(null);
                setStyle("");
                return;
            }
            setText(item.message());
            setStyle("-fx-text-fill: " + colorFor(item.level()) + ";");
        }

        private static String colorFor(LogLevel level) {
            return switch (level) {
                case DEBUG -> "#667085";
                case INFO -> "#101828";
                case WARN -> "#b45309";
                case ERROR -> "#b42318";
            };
        }
    }
}
