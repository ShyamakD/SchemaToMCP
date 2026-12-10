package com.schematomcp.gui.projects;

import com.schematomcp.core.CancellationToken;
import com.schematomcp.core.ProgressListener;
import com.schematomcp.db.ConnectionConfig;
import com.schematomcp.drift.DriftChecker;
import com.schematomcp.drift.DriftReport;
import com.schematomcp.history.HistoryEntry;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TextArea;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.stage.Window;

/**
 * Right-hand details panel for a project on the projects home screen.
 *
 * <p>Shows the remembered connection, the enabled tools from the generated plan and the table
 * count from the saved schema snapshot. The drift check asks for a password in its own dialog,
 * runs on the shared executor and wipes the password characters afterwards.</p>
 */
final class ProjectInspector {

    private final ExecutorService executor;
    private final ScrollPane root = new ScrollPane();
    private final VBox body = new VBox(14);
    private final Label name = new Label();
    private final VBox fields = new VBox(8);
    private final Label toolsTitle = new Label();
    private final VBox tools = new VBox(4);
    private final Label disabled = new Label();
    private final Label tables = new Label();
    private final Label planError = new Label();
    private final Button check = new Button("Check for changes...");
    private final TextArea report = new TextArea();

    private HistoryEntry entry;
    private String checkingOutputDir;

    /**
     * Creates the panel.
     *
     * @param executor executor for the background drift check
     */
    ProjectInspector(ExecutorService executor) {
        this.executor = executor;
        build();
    }

    /**
     * Returns the panel node; hidden until {@link #show(HistoryEntry)} is called.
     *
     * @return panel node
     */
    Node content() {
        return root;
    }

    /**
     * Shows details for the given project.
     *
     * @param project project to inspect
     */
    void show(HistoryEntry project) {
        entry = project;
        checkingOutputDir = null;
        report.clear();
        hideReport();
        check.setDisable(false);
        check.setText("Check for changes...");
        name.setText(ProjectFormat.orUnknown(project.label(), "Untitled project"));

        fields.getChildren().setAll(
                field("Folder", ProjectFormat.orUnknown(project.outputDir(), "(unknown folder)")),
                field("Database", ProjectFormat.database(project.jdbcUrl(), project.schema())),
                field("Schema", ProjectFormat.orUnknown(project.schema(), "?")),
                field("User", ProjectFormat.orUnknown(project.user(), "?")),
                field("Generated", ProjectFormat.orUnknown(project.generatedAt(), "?")));

        ProjectDetails.Details details = ProjectDetails.load(project);
        toolsTitle.setText("Enabled tools (" + details.enabledTools().size() + ")");
        tools.getChildren().clear();
        if (details.enabledTools().isEmpty()) {
            Label empty = new Label("No enabled tools in plan.json.");
            empty.getStyleClass().add("hint");
            tools.getChildren().add(empty);
        } else {
            for (ProjectDetails.ToolRow tool : details.enabledTools()) {
                tools.getChildren().add(toolRow(tool));
            }
        }
        disabled.setText(details.disabledTools() + (details.disabledTools() == 1
                ? " disabled tool" : " disabled tools"));
        if (details.tableCount() == null) {
            tables.setText("no snapshot (generated before change tracking)");
        } else {
            tables.setText("Tables in snapshot: " + details.tableCount());
        }
        String problem = details.planError() != null ? details.planError() : details.snapshotError();
        planError.setText(problem == null ? "" : problem);
        planError.setVisible(problem != null);
        planError.setManaged(problem != null);

        root.setVisible(true);
        root.setManaged(true);
    }

    /**
     * Hides the panel.
     */
    void hide() {
        entry = null;
        checkingOutputDir = null;
        root.setVisible(false);
        root.setManaged(false);
    }

    private void build() {
        root.getStyleClass().add("project-inspector-scroll");
        root.setFitToWidth(true);
        root.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        root.setPrefWidth(390);
        root.setMinWidth(330);
        root.setMaxWidth(470);
        body.getStyleClass().add("project-inspector");
        body.setPadding(new Insets(18));

        name.getStyleClass().add("project-inspector-name");
        name.setWrapText(true);
        Label caption = new Label("Project details");
        caption.getStyleClass().add("section-title");
        Button close = new Button("\u00d7");
        close.getStyleClass().add("ghost");
        close.setOnAction(event -> hide());
        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        HBox header = new HBox(10, caption, spacer, close);
        header.setAlignment(Pos.CENTER_LEFT);

        toolsTitle.getStyleClass().add("section-title");
        disabled.getStyleClass().add("hint");
        tables.getStyleClass().add("project-meta");
        tables.setWrapText(true);
        planError.getStyleClass().add("projects-error");
        planError.setWrapText(true);

        check.getStyleClass().add("secondary");
        check.setOnAction(event -> checkForChanges());

        report.getStyleClass().add("drift-output");
        report.setEditable(false);
        report.setWrapText(false);
        report.setPrefRowCount(12);
        hideReport();

        body.getChildren().addAll(header, name, fields, new Region(), toolsTitle, tools,
                disabled, tables, planError, check, report);
        root.setContent(body);
        root.setVisible(false);
        root.setManaged(false);
    }

    private void checkForChanges() {
        HistoryEntry current = entry;
        if (current == null) {
            return;
        }
        if (current.jdbcUrl() == null || current.jdbcUrl().isBlank()) {
            showReport("No database URL is remembered for this project.");
            return;
        }
        Window owner = root.getScene() == null ? null : root.getScene().getWindow();
        Optional<char[]> answer = ProjectPasswordPrompt.ask(owner,
                ProjectFormat.orUnknown(current.label(), "project"),
                ProjectFormat.database(current.jdbcUrl(), current.schema()));
        if (answer.isEmpty()) {
            return;
        }
        char[] password = answer.get();
        String outputDir = current.outputDir();
        checkingOutputDir = outputDir;
        check.setDisable(true);
        check.setText("Checking...");
        showReport("Checking for changes...");
        executor.submit(() -> {
            String text;
            try {
                ConnectionConfig config = ConnectionConfig.fromJdbcUrl(current.jdbcUrl(),
                        ProjectFormat.orUnknown(current.user(), ""), password,
                        ProjectFormat.orUnknown(current.schema(), "public"));
                DriftChecker.Result result = new DriftChecker(config).check(Path.of(outputDir),
                        ProgressListener.NOOP, new CancellationToken());
                DriftReport drift = result.report();
                text = drift == null ? "No schema drift." : drift.format();
            } catch (Exception e) {
                text = "Could not check for changes: " + messageOf(e);
            } finally {
                Arrays.fill(password, '\0');
            }
            String output = text;
            Platform.runLater(() -> finishCheck(outputDir, output));
        });
    }

    private void finishCheck(String outputDir, String text) {
        if (!Objects.equals(outputDir, checkingOutputDir)) {
            return;
        }
        checkingOutputDir = null;
        check.setDisable(false);
        check.setText("Check for changes...");
        showReport(text);
    }

    private void showReport(String text) {
        report.setText(text);
        report.setVisible(true);
        report.setManaged(true);
    }

    private void hideReport() {
        report.setVisible(false);
        report.setManaged(false);
    }

    private static VBox field(String labelText, String value) {
        Label label = new Label(labelText);
        label.getStyleClass().add("field-label");
        Label text = new Label(value);
        text.getStyleClass().add("projects-field-value");
        text.setWrapText(true);
        return new VBox(2, label, text);
    }

    private static Node toolRow(ProjectDetails.ToolRow tool) {
        Label name = new Label(tool.name());
        name.getStyleClass().add("project-tool-name");
        Label detail = new Label(tool.kind() + "  ·  " + tool.table());
        detail.getStyleClass().add("project-tool-meta");
        VBox row = new VBox(1, name, detail);
        row.getStyleClass().add("project-tool-row");
        return row;
    }

    private static String messageOf(Throwable error) {
        Throwable current = error;
        while (current.getCause() != null && current.getCause() != current) {
            current = current.getCause();
        }
        String message = current.getMessage();
        return message == null || message.isBlank() ? current.getClass().getSimpleName() : message;
    }
}
