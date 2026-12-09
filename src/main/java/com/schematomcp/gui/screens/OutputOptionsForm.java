package com.schematomcp.gui.screens;

import com.schematomcp.core.OutputOptions;
import java.io.File;
import java.util.Objects;
import javafx.geometry.Insets;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.Label;
import javafx.scene.control.TextField;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.DirectoryChooser;
import javafx.stage.Window;

/**
 * Small editor for {@link OutputOptions} used by the Tool Map screen.
 *
 * <p>The form exposes the output folder, server name, Java package, Maven group id and overwrite
 * flag. It reports completeness through {@link #isComplete()} and notifies a listener whenever a
 * value changes so the owning screen can recompute its validity.</p>
 */
public final class OutputOptionsForm extends VBox {

    private final TextField outputDirField = new TextField();
    private final TextField serverNameField = new TextField();
    private final TextField javaPackageField = new TextField();
    private final TextField groupIdField = new TextField();
    private final CheckBox overwriteBox = new CheckBox("Overwrite existing output");

    private Runnable onChanged = () -> {
    };

    /**
     * Creates an empty output options form.
     */
    public OutputOptionsForm() {
        setSpacing(12);
        setPadding(new Insets(0));

        Label heading = new Label("Output options");
        heading.getStyleClass().add("section-title");

        outputDirField.setPromptText("Output folder");
        serverNameField.setPromptText("server-name");
        javaPackageField.setPromptText("shopmcp");
        groupIdField.setPromptText("com.example");

        Button browse = new Button("Browse...");
        browse.getStyleClass().add("secondary");
        browse.setOnAction(event -> browseForFolder());
        HBox folderRow = new HBox(8, outputDirField, browse);
        HBox.setHgrow(outputDirField, Priority.ALWAYS);
        outputDirField.setMaxWidth(Double.MAX_VALUE);

        GridPane grid = new GridPane();
        grid.setHgap(8);
        grid.setVgap(12);
        grid.addRow(0, fieldLabel("Folder"), folderRow);
        grid.addRow(1, fieldLabel("Server name"), serverNameField);
        grid.addRow(2, fieldLabel("Java package"), javaPackageField);
        grid.addRow(3, fieldLabel("Group id"), groupIdField);
        grid.add(overwriteBox, 1, 4);
        GridPane.setHgrow(folderRow, Priority.ALWAYS);
        GridPane.setHgrow(serverNameField, Priority.ALWAYS);
        GridPane.setHgrow(javaPackageField, Priority.ALWAYS);
        GridPane.setHgrow(groupIdField, Priority.ALWAYS);
        serverNameField.setMaxWidth(Double.MAX_VALUE);
        javaPackageField.setMaxWidth(Double.MAX_VALUE);
        groupIdField.setMaxWidth(Double.MAX_VALUE);

        getChildren().addAll(heading, grid);

        outputDirField.textProperty().addListener((obs, oldValue, newValue) -> changed());
        serverNameField.textProperty().addListener((obs, oldValue, newValue) -> changed());
        javaPackageField.textProperty().addListener((obs, oldValue, newValue) -> changed());
        groupIdField.textProperty().addListener((obs, oldValue, newValue) -> changed());
        overwriteBox.selectedProperty().addListener((obs, oldValue, newValue) -> changed());
    }

    /**
     * Sets the callback invoked whenever a field changes.
     *
     * @param handler callback, or {@code null} to clear
     */
    public void setOnChanged(Runnable handler) {
        this.onChanged = handler == null ? () -> {
        } : handler;
    }

    /**
     * Fills the form from existing output options.
     *
     * @param options options to display, or {@code null} to leave the form unchanged
     */
    public void setOptions(OutputOptions options) {
        if (options == null) {
            return;
        }
        outputDirField.setText(Objects.toString(options.outputDir(), ""));
        serverNameField.setText(Objects.toString(options.serverName(), ""));
        javaPackageField.setText(Objects.toString(options.javaPackage(), ""));
        groupIdField.setText(Objects.toString(options.groupId(), ""));
        overwriteBox.setSelected(options.overwrite());
    }

    /**
     * Fills the form with default values.
     *
     * @param serverName default server name
     * @param javaPackage default Java package
     * @param groupId default Maven group id
     * @param outputDir default output folder, possibly empty
     * @param overwrite default overwrite flag
     */
    public void setDefaults(String serverName, String javaPackage, String groupId,
                            String outputDir, boolean overwrite) {
        serverNameField.setText(Objects.toString(serverName, ""));
        javaPackageField.setText(Objects.toString(javaPackage, ""));
        groupIdField.setText(Objects.toString(groupId, ""));
        outputDirField.setText(Objects.toString(outputDir, ""));
        overwriteBox.setSelected(overwrite);
    }

    /**
     * Returns the output options currently entered in the form.
     *
     * @return the entered options
     */
    public OutputOptions toOptions() {
        return new OutputOptions(text(outputDirField), text(serverNameField),
                text(javaPackageField), text(groupIdField), overwriteBox.isSelected());
    }

    /**
     * Returns whether the form is complete enough for generation.
     *
     * <p>The folder, server name and Java package must be non-blank. The group id is optional for
     * validity because the generated project can fall back to its default.</p>
     *
     * @return {@code true} when the folder, server name and package are filled in
     */
    public boolean isComplete() {
        return !text(outputDirField).isBlank() && !text(serverNameField).isBlank()
                && !text(javaPackageField).isBlank();
    }

    private void browseForFolder() {
        DirectoryChooser chooser = new DirectoryChooser();
        chooser.setTitle("Choose output folder");
        String current = text(outputDirField);
        if (!current.isBlank()) {
            File initial = new File(current);
            if (initial.isDirectory()) {
                chooser.setInitialDirectory(initial);
            }
        }
        Window owner = getScene() == null ? null : getScene().getWindow();
        File selected = chooser.showDialog(owner);
        if (selected != null) {
            outputDirField.setText(selected.getAbsolutePath());
        }
    }

    private void changed() {
        onChanged.run();
    }

    private static Label fieldLabel(String text) {
        Label label = new Label(text);
        label.getStyleClass().add("field-label");
        return label;
    }

    private static String text(TextField field) {
        String value = field.getText();
        return value == null ? "" : value.trim();
    }
}
