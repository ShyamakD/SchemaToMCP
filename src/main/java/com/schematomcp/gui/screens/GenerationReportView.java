package com.schematomcp.gui.screens;

import com.schematomcp.core.GenerationResult;
import com.schematomcp.core.PipelineException;
import com.schematomcp.core.Stage;
import com.schematomcp.model.ToolDef;
import java.time.Duration;
import javafx.geometry.Insets;
import javafx.scene.control.Label;
import javafx.scene.control.TextArea;
import javafx.scene.control.TitledPane;
import javafx.scene.layout.VBox;

/**
 * Success summary and failure cards shown below the generation stages.
 *
 * <p>All methods must be called on the JavaFX application thread.</p>
 */
public final class GenerationReportView extends VBox {

    private final VBox summaryCard = new VBox(8);
    private final VBox failureCard = new VBox(8);
    private final Label failureTitle = new Label();
    private final Label failureMessage = new Label();
    private final Label rollbackLabel = new Label("Output folder was not modified");
    private final TextArea failureDetails = new TextArea();
    private final TitledPane failureExpander = new TitledPane("Details", failureDetails);

    /**
     * Creates an empty report area.
     */
    public GenerationReportView() {
        super(12);
        summaryCard.getStyleClass().add("card");
        summaryCard.setPadding(new Insets(16));
        failureCard.getStyleClass().add("card");
        failureCard.setPadding(new Insets(16));
        failureTitle.getStyleClass().addAll("chip", "chip-danger");
        failureMessage.setWrapText(true);
        failureMessage.getStyleClass().add("error-label");
        rollbackLabel.setWrapText(true);
        rollbackLabel.getStyleClass().add("hint");
        failureDetails.getStyleClass().add("mono-area");
        failureDetails.setEditable(false);
        failureDetails.setWrapText(true);
        failureDetails.setPrefRowCount(5);
        failureExpander.setExpanded(false);
        failureCard.getChildren().addAll(failureTitle, failureMessage, rollbackLabel,
                failureExpander);
        summaryCard.setVisible(false);
        summaryCard.setManaged(false);
        failureCard.setVisible(false);
        failureCard.setManaged(false);
        getChildren().addAll(failureCard, summaryCard);
    }

    /**
     * Hides both cards and clears their content.
     */
    public void clear() {
        summaryCard.getChildren().clear();
        summaryCard.setVisible(false);
        summaryCard.setManaged(false);
        failureCard.setVisible(false);
        failureCard.setManaged(false);
        failureMessage.setText("");
        failureDetails.clear();
    }

    /**
     * Shows the success summary card.
     *
     * @param result            successful generation result
     * @param validationElapsed time measured from VALIDATE start to finish
     */
    public void showSummary(GenerationResult result, Duration validationElapsed) {
        long enabled = result.plan().tools().stream().filter(ToolDef::enabled).count();
        Label title = new Label("Generation complete");
        title.getStyleClass().addAll("chip", "chip-success");
        Label tools = new Label("Tools: " + enabled);
        Label files = new Label("Files: " + result.fileCount());
        Label total = new Label("Total time: " + StageRow.formatDuration(result.total()));
        String validation = result.validation().checks().size() + " queries validated in "
                + (validationElapsed == null ? 0 : validationElapsed.toMillis())
                + " ms, sequential estimate "
                + result.validation().sequentialEstimate().toMillis() + " ms";
        Label validationLine = new Label(validation);
        validationLine.getStyleClass().add("hint");
        Label output = new Label("Output: "
                + (result.outputDir() == null ? "-" : result.outputDir().toString()));
        output.setWrapText(true);
        output.getStyleClass().add("hint");
        summaryCard.getChildren().setAll(title, tools, files, total, validationLine, output);
        summaryCard.setVisible(true);
        summaryCard.setManaged(true);
        failureCard.setVisible(false);
        failureCard.setManaged(false);
    }

    /**
     * Shows the red failure card with the failing stage, message and a details expander.
     *
     * @param pipeline  pipeline failure, or {@code null} for a pre-flight failure
     * @param error     thrown error
     * @param cancelled whether the run was cancelled
     */
    public void showFailure(PipelineException pipeline, Throwable error, boolean cancelled) {
        String stageName = pipeline == null ? null : pipeline.stage().toString();
        if (cancelled) {
            failureTitle.setText(stageName == null ? "Generation cancelled"
                    : "Generation cancelled at " + stageName);
        } else if (stageName != null) {
            failureTitle.setText("Generation failed at " + stageName);
        } else {
            failureTitle.setText("Generation failed");
        }
        failureMessage.setText(messageOf(error));
        failureDetails.setText(stackTrace(error));
        failureExpander.setExpanded(false);
        boolean rolledBack = cancelled || pipeline != null
                && (pipeline.stage() == Stage.RENDER || pipeline.stage() == Stage.COMPILE
                || pipeline.stage() == Stage.PUBLISH);
        rollbackLabel.setVisible(rolledBack);
        rollbackLabel.setManaged(rolledBack);
        failureCard.setVisible(true);
        failureCard.setManaged(true);
        summaryCard.setVisible(false);
        summaryCard.setManaged(false);
    }

    private static String messageOf(Throwable error) {
        if (error == null) {
            return "";
        }
        if (error.getMessage() != null && !error.getMessage().isBlank()) {
            return error.getMessage();
        }
        Throwable current = error;
        while (current.getCause() != null && current.getCause() != current) {
            current = current.getCause();
        }
        return current.getMessage() == null ? current.getClass().getSimpleName()
                : current.getMessage();
    }

    private static String stackTrace(Throwable error) {
        if (error == null) {
            return "";
        }
        StringBuilder out = new StringBuilder();
        Throwable current = error;
        while (current != null) {
            if (out.length() > 0) {
                out.append("Caused by: ");
            }
            out.append(current.getClass().getName());
            if (current.getMessage() != null && !current.getMessage().isBlank()) {
                out.append(": ").append(current.getMessage());
            }
            out.append('\n');
            for (StackTraceElement element : current.getStackTrace()) {
                out.append("    at ").append(element).append('\n');
            }
            current = current.getCause();
        }
        return out.toString();
    }
}
