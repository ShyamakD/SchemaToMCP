package com.schematomcp.gui.screens;

import java.util.ArrayDeque;
import java.util.function.Consumer;
import javafx.application.Platform;
import javafx.scene.control.Label;
import javafx.scene.control.TextArea;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;

/**
 * Read-only server output pane capped at 2,000 lines.
 *
 * <p>{@link #consumer()} returns a callback safe to call from the server's background reader
 * thread; it marshals each line onto the JavaFX application thread. All other methods must be
 * called on the JavaFX application thread.</p>
 */
final class ServerLogView extends VBox {

    private static final int MAX_LINES = 2000;

    private final ArrayDeque<String> lines = new ArrayDeque<>();
    private final TextArea area = new TextArea();

    ServerLogView() {
        super(6);
        Label heading = new Label("Server output");
        heading.getStyleClass().add("section-title");
        area.setEditable(false);
        area.setWrapText(false);
        area.getStyleClass().add("mono-area");
        VBox.setVgrow(area, Priority.ALWAYS);
        getChildren().addAll(heading, area);
    }

    Consumer<String> consumer() {
        return line -> {
            try {
                Platform.runLater(() -> append(line));
            } catch (RuntimeException ignored) {
                // The toolkit may already be shutting down.
            }
        };
    }

    void append(String line) {
        if (line == null) {
            return;
        }
        lines.addLast(line);
        boolean trimmed = false;
        while (lines.size() > MAX_LINES) {
            lines.removeFirst();
            trimmed = true;
        }
        if (trimmed) {
            area.setText(String.join(System.lineSeparator(), lines));
        } else {
            area.appendText(line + System.lineSeparator());
        }
        area.setScrollTop(Double.MAX_VALUE);
    }

    void clear() {
        lines.clear();
        area.clear();
    }
}
