package com.schematomcp.gui.projects;

import java.util.Optional;
import javafx.scene.Node;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.PasswordField;
import javafx.scene.layout.VBox;
import javafx.stage.Window;

/**
 * Small dialog that asks for a database password before a drift check.
 *
 * <p>The password is returned as a character array owned by the caller, which is responsible for
 * wiping it after use. It is never stored, logged or written to the project.</p>
 */
final class ProjectPasswordPrompt {

    private ProjectPasswordPrompt() {
    }

    /**
     * Shows the prompt and waits for the user.
     *
     * @param owner   window to float above, may be {@code null}
     * @param project project name shown in the dialog
     * @param target  user and database shown under the title
     * @return the entered password characters, or empty when cancelled
     */
    static Optional<char[]> ask(Window owner, String project, String target) {
        Dialog<char[]> dialog = new Dialog<>();
        if (owner != null) {
            dialog.initOwner(owner);
        }
        dialog.setTitle("Check for changes");
        dialog.setHeaderText(null);

        Label title = new Label("Check " + project);
        title.getStyleClass().add("section-title");
        title.setStyle("-fx-font-size: 18px;");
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

        ButtonType check = new ButtonType("Check", ButtonBar.ButtonData.OK_DONE);
        dialog.getDialogPane().getButtonTypes().addAll(ButtonType.CANCEL, check);
        Node checkButton = dialog.getDialogPane().lookupButton(check);
        checkButton.getStyleClass().add("primary");
        dialog.setResultConverter(button -> button == check
                ? password.getText().toCharArray() : null);
        applyStyles(dialog, owner);
        dialog.setOnShown(event -> password.requestFocus());
        return dialog.showAndWait();
    }

    private static void applyStyles(Dialog<?> dialog, Window owner) {
        if (owner != null && owner.getScene() != null) {
            dialog.getDialogPane().getStylesheets().addAll(owner.getScene().getStylesheets());
        }
    }
}
