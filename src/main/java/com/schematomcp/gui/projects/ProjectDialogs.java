package com.schematomcp.gui.projects;

import com.schematomcp.core.PlanFile;
import com.schematomcp.history.HistoryEntry;
import com.schematomcp.history.HistoryStore;
import java.awt.Desktop;
import java.io.IOException;
import java.nio.file.Path;
import java.util.Optional;
import javafx.scene.Node;
import javafx.scene.control.Alert;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.TextField;
import javafx.scene.control.TextInputDialog;
import javafx.scene.layout.VBox;

/**
 * Dialogs used by the projects home screen.
 */
final class ProjectDialogs {

    private ProjectDialogs() {
    }

    /**
     * Asks for a new display name.
     *
     * @param owner window to float above, may be {@code null}
     * @param entry project to rename
     * @return the entered name, or empty when the dialog was cancelled
     */
    static Optional<String> askRename(javafx.stage.Window owner, HistoryEntry entry) {
        TextInputDialog dialog = new TextInputDialog(entry.label());
        if (owner != null) {
            dialog.initOwner(owner);
        }
        dialog.setTitle("Rename project");
        dialog.setHeaderText(null);
        dialog.setContentText("Display name");
        dialog.getEditor().setPrefWidth(360);
        applyStyles(dialog, owner);
        return dialog.showAndWait().map(String::trim);
    }

    /**
     * Edits the remembered connection details and writes them to the history and plan file.
     *
     * <p>No password is requested or stored here.</p>
     *
     * @param owner window to float above, may be {@code null}
     * @param entry project to update
     * @param store history store to update
     * @return the updated entry, or {@code null} when cancelled or the history could not be saved
     */
    static HistoryEntry editConnection(javafx.stage.Window owner, HistoryEntry entry, HistoryStore store) {
        Dialog<ConnectionValues> dialog = new Dialog<>();
        if (owner != null) {
            dialog.initOwner(owner);
        }
        dialog.setTitle("Edit connection");
        dialog.setHeaderText(null);

        Label title = new Label(entry.label());
        title.getStyleClass().add("section-title");
        title.setStyle("-fx-font-size: 18px;");
        Label hint = new Label("The database password is not stored and is not changed here.");
        hint.getStyleClass().add("hint");
        hint.setWrapText(true);

        TextField url = new TextField(ProjectFormat.orUnknown(entry.jdbcUrl(), ""));
        url.setPromptText("jdbc:postgresql://localhost:5432/database");
        url.setPrefWidth(460);
        TextField user = new TextField(ProjectFormat.orUnknown(entry.user(), ""));
        TextField schema = new TextField(ProjectFormat.orUnknown(entry.schema(), "public"));
        VBox box = new VBox(10, title, hint,
                field("JDBC URL", url), field("User", user), field("Schema", schema));
        box.setPrefWidth(500);
        dialog.getDialogPane().setContent(box);

        ButtonType save = new ButtonType("Save", ButtonBar.ButtonData.OK_DONE);
        dialog.getDialogPane().getButtonTypes().addAll(ButtonType.CANCEL, save);
        Node saveButton = dialog.getDialogPane().lookupButton(save);
        saveButton.getStyleClass().add("primary");
        Runnable validate = () -> saveButton.setDisable(url.getText().isBlank()
                || user.getText().isBlank() || schema.getText().isBlank());
        url.textProperty().addListener((observable, oldValue, newValue) -> validate.run());
        user.textProperty().addListener((observable, oldValue, newValue) -> validate.run());
        schema.textProperty().addListener((observable, oldValue, newValue) -> validate.run());
        validate.run();
        dialog.setResultConverter(button -> button == save
                ? new ConnectionValues(url.getText().trim(), user.getText().trim(),
                        schema.getText().trim())
                : null);
        applyStyles(dialog, owner);

        Optional<ConnectionValues> answer = dialog.showAndWait();
        if (answer.isEmpty()) {
            return null;
        }
        ConnectionValues values = answer.get();
        String sanitizedUrl = PlanFile.sanitizeJdbcUrl(values.jdbcUrl());
        String planError = updatePlan(entry, sanitizedUrl, values.user(), values.schema());
        HistoryEntry updated = new HistoryEntry(entry.name(), entry.outputDir(), entry.planPath(),
                sanitizedUrl, values.schema(), values.user(), entry.toolCount(), entry.generatedAt(),
                entry.displayName());
        try {
            store.update(updated);
        } catch (IOException | RuntimeException e) {
            error(owner, "Could not update the project list: " + messageOf(e));
            return null;
        }
        if (planError != null) {
            error(owner, "The project list was updated, but plan.json could not be changed: "
                    + planError);
        }
        return updated;
    }

    /**
     * Asks whether a project should be removed from the history list only.
     *
     * @param owner window to float above, may be {@code null}
     * @param entry project to remove
     * @return true when the user confirmed
     */
    static boolean confirmRemove(javafx.stage.Window owner, HistoryEntry entry) {
        Alert alert = baseAlert(Alert.AlertType.CONFIRMATION, owner, "Remove project");
        alert.setContentText("Remove " + entry.label()
                + " from the list? The project folder is not changed.");
        ButtonType remove = new ButtonType("Remove", ButtonBar.ButtonData.OK_DONE);
        alert.getButtonTypes().setAll(ButtonType.CANCEL, remove);
        alert.getDialogPane().lookupButton(remove).getStyleClass().add("danger");
        return alert.showAndWait().filter(button -> button == remove).isPresent();
    }

    /**
     * Asks whether the project folder should be moved to the Trash.
     *
     * @param owner window to float above, may be {@code null}
     * @param entry project to delete
     * @return true when the user confirmed
     */
    static boolean confirmDelete(javafx.stage.Window owner, HistoryEntry entry) {
        Alert alert = baseAlert(Alert.AlertType.CONFIRMATION, owner, "Delete project");
        alert.setContentText("Delete " + entry.label() + "?\n\nThe project folder\n"
                + ProjectFormat.orUnknown(entry.outputDir(), "(unknown folder)")
                + "\nwill be moved to the Trash. You can restore it from the Trash.");
        ButtonType delete = new ButtonType("Move to Trash", ButtonBar.ButtonData.OK_DONE);
        alert.getButtonTypes().setAll(ButtonType.CANCEL, delete);
        alert.getDialogPane().lookupButton(delete).getStyleClass().add("danger");
        return alert.showAndWait().filter(button -> button == delete).isPresent();
    }

    /**
     * Reports whether the platform can move files to the Trash.
     *
     * @return true when the Trash action is available
     */
    static boolean trashSupported() {
        try {
            return Desktop.isDesktopSupported()
                    && Desktop.getDesktop().isSupported(Desktop.Action.MOVE_TO_TRASH);
        } catch (RuntimeException e) {
            return false;
        }
    }

    /**
     * Moves a folder to the platform Trash.
     *
     * @param folder folder to move
     * @return true when the platform reported success
     * @throws IOException when the file manager could not perform the move
     */
    static boolean moveToTrash(Path folder) throws IOException {
        return Desktop.getDesktop().moveToTrash(folder.toFile());
    }

    private static String updatePlan(HistoryEntry entry, String jdbcUrl, String user, String schema) {
        try {
            Path file = Path.of(entry.planPath());
            PlanFile loaded = PlanFile.load(file);
            PlanFile updated = new PlanFile(loaded.specVersion(), jdbcUrl, user, schema,
                    loaded.selection(), loaded.plan(), loaded.output());
            PlanFile.save(file, updated);
            return null;
        } catch (IOException | RuntimeException e) {
            return messageOf(e);
        }
    }

    private static VBox field(String labelText, TextField field) {
        Label label = new Label(labelText);
        label.getStyleClass().add("field-label");
        return new VBox(4, label, field);
    }

    private static Alert baseAlert(Alert.AlertType type, javafx.stage.Window owner, String title) {
        Alert alert = new Alert(type);
        if (owner != null) {
            alert.initOwner(owner);
        }
        alert.setTitle(title);
        alert.setHeaderText(null);
        applyStyles(alert, owner);
        return alert;
    }

    private static void error(javafx.stage.Window owner, String text) {
        Alert alert = baseAlert(Alert.AlertType.ERROR, owner, "Projects");
        alert.setContentText(text);
        alert.showAndWait();
    }

    private static void applyStyles(Dialog<?> dialog, javafx.stage.Window owner) {
        if (owner != null && owner.getScene() != null) {
            dialog.getDialogPane().getStylesheets().addAll(owner.getScene().getStylesheets());
        }
    }

    private static String messageOf(Throwable error) {
        Throwable current = error;
        while (current.getCause() != null && current.getCause() != current) {
            current = current.getCause();
        }
        String message = current.getMessage();
        return message == null || message.isBlank() ? current.getClass().getSimpleName() : message;
    }

    /**
     * Values entered in the connection editor.
     *
     * @param jdbcUrl JDBC URL
     * @param user    database user
     * @param schema  schema name
     */
    private record ConnectionValues(String jdbcUrl, String user, String schema) {
    }
}
