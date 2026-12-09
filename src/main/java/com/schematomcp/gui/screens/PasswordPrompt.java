package com.schematomcp.gui.screens;

import java.util.Optional;
import javafx.scene.Node;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.PasswordField;
import javafx.scene.layout.VBox;
import javafx.stage.Window;

/**
 * Small floating dialog that asks only for the database password when a saved project is reopened.
 */
final class PasswordPrompt {

    private PasswordPrompt() {
    }

    /**
     * Shows the dialog and waits for an answer.
     *
     * @param owner   window to float above, may be {@code null}
     * @param project project name shown in the title
     * @param target  user and database shown under the title
     * @return the password, or empty when the dialog was cancelled
     */
    static Optional<String> ask(Window owner, String project, String target) {
        Dialog<String> dialog = new Dialog<>();
        if (owner != null) {
            dialog.initOwner(owner);
        }
        dialog.setTitle("Reconnect");
        dialog.setHeaderText(null);

        Label title = new Label("Open " + project);
        title.getStyleClass().add("screen-heading");
        title.setStyle("-fx-font-size: 22px;");
        Label detail = new Label(target);
        detail.getStyleClass().add("hint");
        Label prompt = new Label("Database password");
        prompt.getStyleClass().add("field-label");
        PasswordField password = new PasswordField();
        password.setPromptText("Password");
        password.setPrefWidth(340);
        VBox box = new VBox(10, title, detail, prompt, password);
        box.setPrefWidth(380);
        dialog.getDialogPane().setContent(box);

        ButtonType connect = new ButtonType("Connect", javafx.scene.control.ButtonBar.ButtonData.OK_DONE);
        dialog.getDialogPane().getButtonTypes().addAll(ButtonType.CANCEL, connect);
        Node connectButton = dialog.getDialogPane().lookupButton(connect);
        connectButton.getStyleClass().add("primary");
        dialog.setResultConverter(button -> button == connect ? password.getText() : null);

        if (owner != null && owner.getScene() != null) {
            dialog.getDialogPane().getStylesheets().addAll(owner.getScene().getStylesheets());
        }
        dialog.setOnShown(event -> password.requestFocus());
        return dialog.showAndWait();
    }
}
