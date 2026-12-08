package com.schematomcp.gui.screens;

import com.schematomcp.ai.AiConfig;
import com.schematomcp.ai.Change;
import com.schematomcp.ai.DescriptionEnhancer;
import com.schematomcp.ai.EnhanceResult;
import com.schematomcp.ai.OpenAiCompatibleClient;
import com.schematomcp.core.CancellationToken;
import com.schematomcp.gui.FxProgressAdapter;
import com.schematomcp.model.SchemaModel;
import com.schematomcp.model.ToolDef;
import com.schematomcp.model.ToolPlan;
import com.schematomcp.plan.ToolEdits;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.function.Consumer;
import java.util.function.Function;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.concurrent.Task;
import javafx.geometry.Insets;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.cell.CheckBoxTableCell;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.ProgressIndicator;
import javafx.scene.control.TableCell;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.Modality;
import javafx.stage.Window;

/**
 * Modal review dialog for AI-suggested tool titles and descriptions.
 *
 * <p>Every change is shown with an accept checkbox; applying sends only the accepted changes back
 * to the owning screen, which updates the shared plan through {@link ToolEdits#describe}.</p>
 */
public final class AiDiffDialog {

    private final EnhanceResult result;
    private final Consumer<List<Change>> applier;
    private final List<Row> rows = new ArrayList<>();
    private final Dialog<ButtonType> dialog = new Dialog<>();
    private final ButtonType applyType = new ButtonType("Apply", ButtonBar.ButtonData.OK_DONE);

    /**
     * Creates the dialog.
     *
     * @param owner   owner window, may be {@code null}
     * @param result  enhancement result to display
     * @param applier receives the accepted changes when the user presses Apply
     * @throws NullPointerException if {@code result} or {@code applier} is {@code null}
     */
    public AiDiffDialog(Window owner, EnhanceResult result, Consumer<List<Change>> applier) {
        this.result = Objects.requireNonNull(result, "result");
        this.applier = Objects.requireNonNull(applier, "applier");
        build(owner);
    }

    /**
     * Shows the dialog and, when the user presses Apply, forwards the accepted changes.
     */
    public void showAndWait() {
        Optional<ButtonType> choice = dialog.showAndWait();
        if (choice.isPresent() && choice.get() == applyType) {
            List<Change> accepted = new ArrayList<>();
            for (Row row : rows) {
                if (row.accept.get()) {
                    accepted.add(row.change);
                }
            }
            if (!accepted.isEmpty()) {
                applier.accept(accepted);
            }
        }
    }

    /**
     * Runs the enhancer in a background task and reports the result on the JavaFX thread.
     *
     * @param config     AI configuration
     * @param plan       plan to enhance
     * @param model      schema model used to build the prompt
     * @param executor   shared executor for the task
     * @param progress   progress indicator updated while the task runs
     * @param onFinished receives the result, or {@code null} when the task fails or is cancelled
     */
    public static void enhance(AiConfig config, ToolPlan plan, SchemaModel model,
                               ExecutorService executor, ProgressIndicator progress,
                               Consumer<EnhanceResult> onFinished) {
        FxProgressAdapter listener = new FxProgressAdapter(message -> { },
                progress::setProgress, (level, message) -> { });
        progress.setProgress(ProgressIndicator.INDETERMINATE_PROGRESS);
        Task<EnhanceResult> task = new Task<>() {
            @Override
            protected EnhanceResult call() {
                return new DescriptionEnhancer(new OpenAiCompatibleClient(config), 4)
                        .enhance(plan, model, listener, new CancellationToken());
            }
        };
        task.setOnSucceeded(event -> onFinished.accept(task.getValue()));
        task.setOnFailed(event -> onFinished.accept(null));
        task.setOnCancelled(event -> onFinished.accept(null));
        executor.submit(task);
    }

    /**
     * Returns a copy of the plan with the accepted titles and descriptions applied.
     *
     * @param plan    plan to copy
     * @param changes accepted changes
     * @return the updated plan, or the input plan when there is nothing to apply
     */
    public static ToolPlan apply(ToolPlan plan, List<Change> changes) {
        if (plan == null || changes == null || changes.isEmpty()) {
            return plan;
        }
        Map<String, Change> byName = new HashMap<>();
        for (Change change : changes) {
            byName.put(change.toolName(), change);
        }
        List<ToolDef> tools = new ArrayList<>(plan.tools().size());
        for (ToolDef tool : plan.tools()) {
            Change change = byName.get(tool.name());
            tools.add(change == null ? tool
                    : ToolEdits.describe(tool, change.newTitle(), change.newDescription()));
        }
        return ToolEdits.replaceAll(plan, tools);
    }

    private void build(Window owner) {
        if (owner != null) {
            dialog.initOwner(owner);
            dialog.initModality(Modality.WINDOW_MODAL);
        } else {
            dialog.initModality(Modality.APPLICATION_MODAL);
        }
        dialog.setTitle("AI description changes");
        dialog.setResizable(true);

        for (Change change : result.changes()) {
            rows.add(new Row(change));
        }
        TableView<Row> table = new TableView<>();
        table.setEditable(true);
        table.setPlaceholder(new Label("No tools were changed."));
        table.getItems().setAll(rows);

        TableColumn<Row, Boolean> accept = new TableColumn<>("Accept");
        accept.setPrefWidth(70);
        accept.setEditable(true);
        accept.setCellValueFactory(cell -> cell.getValue().accept);
        accept.setCellFactory(CheckBoxTableCell.forTableColumn(accept));

        TableColumn<Row, String> tool = textColumn("Tool", Change::toolName, 160);
        TableColumn<Row, String> oldText = textColumn("Old description",
                Change::oldDescription, 300);
        TableColumn<Row, String> newText = textColumn("New description",
                Change::newDescription, 300);
        table.getColumns().add(accept);
        table.getColumns().add(tool);
        table.getColumns().add(oldText);
        table.getColumns().add(newText);

        Button acceptAll = new Button("Accept all");
        acceptAll.setOnAction(event -> setAll(true));
        Button rejectAll = new Button("Reject all");
        rejectAll.setOnAction(event -> setAll(false));
        HBox actions = new HBox(8, acceptAll, rejectAll);

        Label kept = new Label(result.tablesFailed() + " table(s) kept their original text");
        boolean showKept = result.changes().isEmpty() || result.tablesFailed() > 0;
        kept.setVisible(showKept);
        kept.setManaged(showKept);

        VBox content = new VBox(10, kept, actions, table);
        content.setPadding(new Insets(12));
        VBox.setVgrow(table, Priority.ALWAYS);

        ButtonType cancelType = new ButtonType("Cancel", ButtonBar.ButtonData.CANCEL_CLOSE);
        dialog.getDialogPane().getButtonTypes().addAll(applyType, cancelType);
        dialog.getDialogPane().setContent(content);
        dialog.getDialogPane().setPrefSize(900, 520);
    }

    private void setAll(boolean accepted) {
        for (Row row : rows) {
            row.accept.set(accepted);
        }
    }

    private static TableColumn<Row, String> textColumn(String title,
                                                       Function<Change, String> value,
                                                       double width) {
        TableColumn<Row, String> column = new TableColumn<>(title);
        column.setPrefWidth(width);
        column.setCellValueFactory(cell -> new ReadOnlyStringWrapper(
                Objects.toString(value.apply(cell.getValue().change), "")));
        column.setCellFactory(ignored -> new TableCell<>() {
            private final Label label = new Label();

            {
                label.setWrapText(true);
                label.setMaxWidth(Double.MAX_VALUE);
            }

            @Override
            protected void updateItem(String item, boolean empty) {
                super.updateItem(item, empty);
                if (empty) {
                    setGraphic(null);
                } else {
                    label.setText(item);
                    setGraphic(label);
                }
            }
        });
        return column;
    }

    private static final class Row {

        private final Change change;
        private final SimpleBooleanProperty accept = new SimpleBooleanProperty(true);

        private Row(Change change) {
            this.change = change;
        }
    }
}
