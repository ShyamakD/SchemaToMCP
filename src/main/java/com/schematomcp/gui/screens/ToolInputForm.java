package com.schematomcp.gui.screens;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.schematomcp.testclient.InputFields;
import com.schematomcp.testclient.ToolInfo;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import javafx.scene.Node;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Control;
import javafx.scene.control.Label;
import javafx.scene.control.Spinner;
import javafx.scene.control.TextField;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;

/**
 * Builds the argument form for the tool selected on the Test screen.
 *
 * <p>The form is rebuilt from the tool's input schema each time {@link #show(ToolInfo)} is called.
 * Widget choices follow the schema: required integers use an editable {@link Spinner}, enumerations
 * use a {@link ComboBox}, booleans use a {@link CheckBox} and every other field uses a
 * {@link TextField}. Values are converted back into JSON-RPC arguments by {@link #arguments()}.</p>
 */
public final class ToolInputForm {

    private final VBox root = new VBox(8);
    private final GridPane grid = new GridPane();
    private final Label hint = new Label("Select a tool to see its parameters.");
    private final Map<String, Control> controls = new LinkedHashMap<>();
    private List<InputFields.Field> fields = List.of();

    /**
     * Creates an empty form showing a placeholder hint.
     */
    public ToolInputForm() {
        grid.setHgap(10);
        grid.setVgap(8);
        hint.setWrapText(true);
        root.getChildren().addAll(grid, hint);
    }

    /**
     * Returns the root node to place in the screen.
     *
     * @return the form root
     */
    public Node node() {
        return root;
    }

    /**
     * Rebuilds the form for the given tool.
     *
     * @param tool the selected tool, or {@code null} to show an empty form
     */
    public void show(ToolInfo tool) {
        clear();
        if (tool == null) {
            return;
        }
        fields = InputFields.parse(tool.inputSchema());
        if (fields.isEmpty()) {
            hint.setText("This tool has no parameters.");
            return;
        }
        hint.setVisible(false);
        hint.setManaged(false);
        for (int row = 0; row < fields.size(); row++) {
            InputFields.Field field = fields.get(row);
            Label label = new Label(field.name() + (field.required() ? " *" : ""));
            Control control = createControl(field);
            if (field.description() != null && !field.description().isBlank()) {
                Tooltip tooltip = new Tooltip(field.description());
                label.setTooltip(tooltip);
                control.setTooltip(tooltip);
            }
            grid.addRow(row, label, control);
            if (control instanceof TextField || control instanceof ComboBox<?>) {
                control.setMaxWidth(Double.MAX_VALUE);
                GridPane.setHgrow(control, Priority.ALWAYS);
            }
            controls.put(field.name(), control);
        }
    }

    /**
     * Collects the current widget values into JSON-RPC arguments.
     *
     * @return the argument object
     * @throws IllegalArgumentException when a required value is missing or a value cannot be parsed
     */
    public ObjectNode arguments() throws IllegalArgumentException {
        Map<String, String> values = new LinkedHashMap<>();
        for (InputFields.Field field : fields) {
            Control control = controls.get(field.name());
            if (control != null) {
                values.put(field.name(), read(control));
            }
        }
        return InputFields.toArguments(fields, values);
    }

    /**
     * Removes all fields and restores the placeholder hint.
     */
    public void clear() {
        fields = List.of();
        controls.clear();
        grid.getChildren().clear();
        hint.setText("Select a tool to see its parameters.");
        hint.setVisible(true);
        hint.setManaged(true);
    }

    private static Control createControl(InputFields.Field field) {
        List<String> enums = field.enumValues();
        if (enums != null && !enums.isEmpty()) {
            ComboBox<String> combo = new ComboBox<>();
            combo.getItems().setAll(enums);
            if (field.required()) {
                combo.setValue(enums.get(0));
            }
            return combo;
        }
        String type = field.type() == null ? "string" : field.type();
        if (type.equalsIgnoreCase("integer")) {
            if (field.required()) {
                Spinner<Integer> spinner = new Spinner<>(0, Integer.MAX_VALUE, 1);
                spinner.setEditable(true);
                return spinner;
            }
            return new TextField();
        }
        if (type.equalsIgnoreCase("boolean")) {
            return new CheckBox();
        }
        TextField text = new TextField();
        if (!field.required()) {
            text.setPromptText("optional");
        }
        return text;
    }

    private static String read(Control control) {
        if (control instanceof CheckBox checkBox) {
            return Boolean.toString(checkBox.isSelected());
        }
        if (control instanceof Spinner<?> spinner) {
            String text = spinner.getEditor().getText();
            if (text != null && !text.isBlank()) {
                return text.trim();
            }
            Object value = spinner.getValue();
            return value == null ? "" : value.toString();
        }
        if (control instanceof ComboBox<?> combo) {
            Object value = combo.getValue();
            return value == null ? "" : value.toString();
        }
        if (control instanceof TextField textField) {
            return textField.getText() == null ? "" : textField.getText();
        }
        return "";
    }
}
