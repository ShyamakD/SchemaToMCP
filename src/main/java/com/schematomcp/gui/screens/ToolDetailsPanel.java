package com.schematomcp.gui.screens;

import com.schematomcp.model.ParamDef;
import com.schematomcp.model.SchemaModel;
import com.schematomcp.model.ToolDef;
import com.schematomcp.plan.InputSchemas;
import com.schematomcp.plan.ToolEdits;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import javafx.geometry.Insets;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ListView;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;

/**
 * Right-hand editor for the tool selected on the Tool Map.
 *
 * <p>The panel edits only descriptive fields: name (live validated), title and description. SQL
 * and the generated input schema are shown read-only. All plan changes are delegated to the
 * owning screen through the {@link Host} interface so the diagram, table and shared wizard state
 * stay in sync.</p>
 */
public final class ToolDetailsPanel extends VBox {

    /**
     * Callbacks the panel uses to read and update the owning screen's plan.
     */
    public interface Host {

        /**
         * Validates a candidate tool name without applying it.
         *
         * @param index     index of the tool being edited
         * @param candidate proposed name
         * @return an empty optional when valid, otherwise a message
         */
        Optional<String> validateName(int index, String candidate);

        /**
         * Applies the edited tool at the given index.
         *
         * @param index   index of the tool
         * @param updated replacement tool
         */
        void applyTool(int index, ToolDef updated);

        /**
         * Restores the tool at the given index from the default plan.
         *
         * @param index index of the tool
         * @return the restored tool, or {@code null} when no default is available
         */
        ToolDef resetTool(int index);

        /**
         * Returns the introspected schema model used to build the input schema.
         *
         * @return schema model, or {@code null} when unavailable
         */
        SchemaModel schemaModel();
    }

    private final Host host;
    private final Label placeholder = new Label("Select a tool to edit its details.");
    private final VBox editor = new VBox(8);
    private final TextField nameField = new TextField();
    private final Label nameError = new Label();
    private final TextField titleField = new TextField();
    private final TextArea descriptionArea = new TextArea();
    private final TextArea sqlArea = new TextArea();
    private final TextArea schemaArea = new TextArea();
    private final ListView<String> paramsList = new ListView<>();
    private final Button resetButton = new Button("Reset to defaults");

    private int index = -1;
    private ToolDef tool;
    private boolean updating;

    /**
     * Creates the details panel.
     *
     * @param host callback bridge to the owning screen
     * @throws NullPointerException if {@code host} is {@code null}
     */
    public ToolDetailsPanel(Host host) {
        this.host = Objects.requireNonNull(host, "host");
        setSpacing(12);
        setPadding(new Insets(0));
        setMinWidth(300);

        placeholder.setWrapText(true);
        placeholder.getStyleClass().add("placeholder-body");

        Label heading = new Label("Tool details");
        heading.getStyleClass().add("section-title");
        buildEditor();
        editor.setVisible(false);
        editor.setManaged(false);
        placeholder.setVisible(true);
        placeholder.setManaged(true);
        getChildren().addAll(heading, placeholder, editor);
        setTool(-1, null);
    }

    /**
     * Displays the given tool.
     *
     * @param index index of the tool in the plan, or a negative value for no selection
     * @param tool  tool to edit, or {@code null} for no selection
     */
    public void setTool(int index, ToolDef tool) {
        if (this.index == index && Objects.equals(this.tool, tool)) {
            return;
        }
        this.index = index;
        this.tool = tool;
        boolean hasTool = tool != null;
        editor.setVisible(hasTool);
        editor.setManaged(hasTool);
        placeholder.setVisible(!hasTool);
        placeholder.setManaged(!hasTool);

        updating = true;
        try {
            nameError.setText("");
            nameField.setText(hasTool ? Objects.toString(tool.name(), "") : "");
            titleField.setText(hasTool ? Objects.toString(tool.title(), "") : "");
            descriptionArea.setText(hasTool ? Objects.toString(tool.description(), "") : "");
            sqlArea.setText(hasTool ? Objects.toString(tool.sql(), "") : "");
            schemaArea.setText(hasTool ? prettySchema(tool) : "");
            paramsList.getItems().setAll(hasTool ? paramLines(tool) : List.<String>of());
        } finally {
            updating = false;
        }
    }

    private void buildEditor() {
        Label nameLabel = fieldLabel("Name");
        nameField.setPromptText("tool_name");
        nameError.setWrapText(true);
        nameError.getStyleClass().add("error-label");

        Label titleLabel = fieldLabel("Title");
        titleField.setPromptText("Short human-readable title");

        Label descriptionLabel = fieldLabel("Description");
        descriptionArea.setWrapText(true);
        descriptionArea.setPrefRowCount(3);

        Label sqlLabel = fieldLabel("SQL (read-only)");
        configureReadOnlyArea(sqlArea, 6);

        Label schemaLabel = fieldLabel("Input schema (read-only)");
        configureReadOnlyArea(schemaArea, 8);

        Label paramsLabel = fieldLabel("Parameters");
        paramsList.setPrefHeight(90);
        paramsList.setFocusTraversable(false);

        Button improveButton = new Button("Improve descriptions with AI");
        improveButton.getStyleClass().add("secondary");
        improveButton.setDisable(true);
        improveButton.setTooltip(new Tooltip("AI step is not configured"));
        resetButton.getStyleClass().add("ghost");
        resetButton.setOnAction(event -> resetSelected());

        HBox buttons = new HBox(12, resetButton, improveButton);

        editor.getChildren().addAll(nameLabel, nameField, nameError, titleLabel, titleField,
                descriptionLabel, descriptionArea, sqlLabel, sqlArea, schemaLabel, schemaArea,
                paramsLabel, paramsList, buttons);
        VBox.setVgrow(schemaArea, Priority.SOMETIMES);

        nameField.textProperty().addListener((obs, oldValue, newValue) -> onNameChanged(newValue));
        titleField.textProperty().addListener((obs, oldValue, newValue) -> onTitleChanged(newValue));
        descriptionArea.textProperty().addListener(
                (obs, oldValue, newValue) -> onDescriptionChanged(newValue));
    }

    private void configureReadOnlyArea(TextArea area, int rows) {
        area.setEditable(false);
        area.setWrapText(false);
        area.setPrefRowCount(rows);
        area.getStyleClass().add("mono-area");
    }

    private static Label fieldLabel(String text) {
        Label label = new Label(text);
        label.getStyleClass().add("field-label");
        return label;
    }

    private void onNameChanged(String candidate) {
        if (updating || tool == null) {
            return;
        }
        String name = candidate == null ? "" : candidate;
        Optional<String> error = host.validateName(index, name);
        if (error.isPresent()) {
            nameError.setText(error.get());
            return;
        }
        nameError.setText("");
        if (!Objects.equals(name, tool.name())) {
            apply(ToolEdits.rename(tool, name));
        }
    }

    private void onTitleChanged(String title) {
        if (updating || tool == null) {
            return;
        }
        String value = title == null ? "" : title;
        if (!Objects.equals(value, tool.title())) {
            apply(ToolEdits.describe(tool, value, tool.description()));
        }
    }

    private void onDescriptionChanged(String description) {
        if (updating || tool == null) {
            return;
        }
        String value = description == null ? "" : description;
        if (!Objects.equals(value, tool.description())) {
            apply(ToolEdits.describe(tool, tool.title(), value));
        }
    }

    private void apply(ToolDef updated) {
        tool = updated;
        host.applyTool(index, updated);
    }

    private void resetSelected() {
        if (tool == null) {
            return;
        }
        ToolDef restored = host.resetTool(index);
        if (restored != null) {
            setTool(index, restored);
        }
    }

    private String prettySchema(ToolDef selected) {
        SchemaModel model = host.schemaModel();
        if (model == null) {
            return "Input schema unavailable: no schema model.";
        }
        try {
            return InputSchemas.pretty(InputSchemas.build(selected, model));
        } catch (RuntimeException e) {
            return "Unable to build input schema: " + e.getMessage();
        }
    }

    private static List<String> paramLines(ToolDef selected) {
        List<String> lines = new ArrayList<>();
        for (ParamDef param : selected.params()) {
            if (param == null) {
                continue;
            }
            String kind = param.type() == null ? "unknown" : param.type().jsonSchemaType();
            String required = param.required() ? " (required)" : " (optional)";
            String description = param.description() == null ? "" : param.description();
            lines.add(param.name() + required + " : " + kind + " - " + description);
        }
        return lines;
    }
}
