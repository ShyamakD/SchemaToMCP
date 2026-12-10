package com.schematomcp.gui.screens;

import com.schematomcp.core.CancellationToken;
import com.schematomcp.core.GenerationPipeline;
import com.schematomcp.core.GenerationRequest;
import com.schematomcp.core.GenerationResult;
import com.schematomcp.core.LogLevel;
import com.schematomcp.core.PipelineException;
import com.schematomcp.core.ProgressListener;
import com.schematomcp.core.Stage;
import com.schematomcp.core.StageResult;
import com.schematomcp.gui.WizardScreen;
import com.schematomcp.gui.WizardState;
import com.schematomcp.history.HistoryEntry;
import com.schematomcp.history.HistoryStore;
import com.schematomcp.model.SchemaModel;
import com.schematomcp.model.ToolPlan;
import com.schematomcp.plan.PlannerOptions;
import java.awt.Desktop;
import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import javafx.application.Platform;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.beans.value.ObservableBooleanValue;
import javafx.concurrent.Task;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.input.Clipboard;
import javafx.scene.input.ClipboardContent;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;

/**
 * Generate screen: runs the post-planning pipeline stages with per-stage progress, a live log,
 * a success summary and a rollback-aware failure card. Work runs in a {@link Task} on
 * {@link WizardState#executor()} with callbacks marshalled through {@link Platform#runLater}.
 */
public final class GenerateScreen implements WizardScreen {
    private final BorderPane root = new BorderPane();
    private final SimpleBooleanProperty valid = new SimpleBooleanProperty(false);
    private final GenerationStagesView stages = new GenerationStagesView();
    private final GenerationLogView log = new GenerationLogView();
    private final GenerationReportView report = new GenerationReportView();
    private final Button generateButton = new Button("Generate");
    private final Button cancelButton = new Button("Cancel");
    private final Button openButton = new Button("Open output folder");
    private final Button copyButton = new Button("Copy run command");

    private WizardState state;
    private Task<GenerationResult> runningTask;
    private CancellationToken cancelToken;
    private volatile long validateStartNanos = -1;
    private volatile Duration validationElapsed = Duration.ZERO;
    private Path lastOutput;
    private String lastServerName;
    /**
     * Creates the Generate screen and its controls.
     */
    public GenerateScreen() {
        root.setTop(stages); root.setCenter(log);
        root.setBottom(buildBottom());
        BorderPane.setMargin(root.getCenter(), new Insets(12, 0, 12, 0));
    }

    @Override
    public String title() {
        return "Generate";
    }

    @Override
    public Node content() {
        return root;
    }

    @Override
    public ObservableBooleanValue valid() {
        return valid;
    }

    @Override
    public void onEnter(WizardState state) {
        this.state = state;
        if (runningTask != null) {
            return;
        }
        clearResults();
        generateButton.setDisable(!prerequisitesPresent());
    }

    private Node buildBottom() {
        generateButton.setOnAction(event -> startGeneration());
        cancelButton.setOnAction(event -> cancelRun());
        openButton.setOnAction(event -> openOutputFolder());
        copyButton.setOnAction(event -> copyRunCommand());
        cancelButton.setDisable(true); openButton.setDisable(true); copyButton.setDisable(true);

        generateButton.getStyleClass().add("primary");
        cancelButton.getStyleClass().add("danger");
        openButton.getStyleClass().add("secondary");
        copyButton.getStyleClass().add("ghost");

        HBox buttons = new HBox(12, generateButton, cancelButton, openButton, copyButton);
        buttons.setAlignment(Pos.CENTER_LEFT);
        VBox bottom = new VBox(12, report, buttons);
        bottom.setPadding(new Insets(12, 0, 0, 0));
        return bottom;
    }

    private boolean prerequisitesPresent() {
        return state != null && state.config().get() != null && state.model().get() != null
                && state.plan().get() != null && state.output().get() != null;
    }

    private void startGeneration() {
        if (runningTask != null || state == null) return;
        if (!prerequisitesPresent()) {
            report.showFailure(null, new IllegalStateException(
                    "Connect, introspect a schema and plan tools first."), false);
            return;
        }
        ToolPlan plan = state.plan().get();
        SchemaModel model = state.model().get();
        GenerationRequest request;
        try {
            request = new GenerationRequest(state.config().get(), state.schema().get(),
                    state.selection().get(),
                    new PlannerOptions(plan.serverName(), plan.javaPackage()),
                    state.output().get(), false);
        } catch (RuntimeException e) {
            valid.set(false);
            report.showFailure(null, e, false);
            return;
        }

        clearResults();
        lastServerName = plan.serverName();
        CancellationToken token = new CancellationToken();
        cancelToken = token;
        ProgressListener listener = createListener();
        GenerationPipeline pipeline = new GenerationPipeline();
        Task<GenerationResult> task = new Task<>() {
            @Override
            protected GenerationResult call() throws Exception {
                return pipeline.generate(request, model, plan, listener, token);
            }
        };
        runningTask = task;
        state.generating().set(true);
        generateButton.setDisable(true);
        cancelButton.setDisable(false);
        openButton.setDisable(true);
        copyButton.setDisable(true);
        task.setOnSucceeded(event -> onSuccess(task.getValue()));
        task.setOnFailed(event -> onFailure(task.getException()));
        state.executor().submit(task);
    }

    private void cancelRun() {
        CancellationToken token = cancelToken;
        if (token != null) {
            cancelButton.setDisable(true);
            token.cancel();
            log.append(LogLevel.WARN, "Cancellation requested.");
        }
    }

    private void onSuccess(GenerationResult result) {
        runningTask = null;
        cancelToken = null;
        state.generating().set(false);
        lastOutput = result.outputDir();
        state.result().set(result);
        state.drift().set(null);
        state.notice().set(null);
        var config = state.config().get();
        var schema = state.schema().get();
        state.executor().submit(() -> {
            try {
                HistoryStore.defaultStore().record(HistoryEntry.from(result.plan().serverName(),
                        result.outputDir(), config.jdbcUrl(), schema, config.user(),
                        (int) result.plan().tools().stream().filter(tool -> tool.enabled()).count()));
            } catch (IOException e) {
                Platform.runLater(() -> log.append(LogLevel.WARN,
                        "Could not save project history: " + e.getMessage()));
            }
        });
        report.showSummary(result, validationElapsed);
        valid.set(true);
        stages.complete();
        generateButton.setDisable(false);
        cancelButton.setDisable(true);
        openButton.setDisable(lastOutput == null);
        copyButton.setDisable(lastOutput == null || lastServerName == null || lastServerName.isBlank());
        log.append(LogLevel.INFO, "Generation finished successfully.");
    }

    private void onFailure(Throwable error) {
        runningTask = null;
        cancelToken = null;
        state.generating().set(false);
        PipelineException pipeline = asPipeline(error);
        boolean cancelled = pipeline != null && pipeline.exitCode() == 130;
        Stage stage = pipeline == null ? null : pipeline.stage();
        stages.markUnfinished(stage, cancelled ? StageResult.CANCELLED : StageResult.FAILED);
        report.showFailure(pipeline, error, cancelled);
        valid.set(false);
        generateButton.setDisable(!prerequisitesPresent());
        cancelButton.setDisable(true);
        openButton.setDisable(true);
        copyButton.setDisable(true);
        log.append(LogLevel.ERROR, cancelled ? "Generation cancelled." : "Generation failed.");
    }

    private ProgressListener createListener() {
        return new ProgressListener() {
            @Override
            public void stageStarted(Stage stage, int totalUnits) {
                if (stage == Stage.VALIDATE) {
                    validateStartNanos = System.nanoTime();
                }
                Platform.runLater(() -> {
                    stages.stageStarted(stage, totalUnits); log.append(LogLevel.INFO, stage + " started");
                });
            }

            @Override
            public void unitCompleted(Stage stage, String unitName) {
                Platform.runLater(() -> {
                    stages.unitCompleted(stage); log.append(LogLevel.DEBUG, stage + ": " + unitName);
                });
            }

            @Override
            public void log(LogLevel level, String message) {
                Platform.runLater(() -> log.append(level, message));
            }

            @Override
            public void stageFinished(Stage stage, StageResult result) {
                if (stage == Stage.VALIDATE && validateStartNanos > 0) {
                    validationElapsed = Duration.ofNanos(System.nanoTime() - validateStartNanos);
                    validateStartNanos = -1;
                }
                Platform.runLater(() -> {
                    StageResult safe = result == null ? StageResult.FAILED : result;
                    stages.stageFinished(stage, safe);
                    log.append(safe == StageResult.FAILED ? LogLevel.ERROR : LogLevel.INFO, stage + ": " + safe);
                });
            }
        };
    }

    private void clearResults() {
        log.clear();
        stages.reset();
        report.clear();
        validateStartNanos = -1;
        validationElapsed = Duration.ZERO;
        valid.set(false);
        lastOutput = null;
        lastServerName = null;
        if (state != null) state.result().set(null);
    }

    private void openOutputFolder() {
        Path output = lastOutput;
        if (output == null || state == null) return;
        state.executor().submit(() -> {
            try {
                if (!Desktop.isDesktopSupported()) {
                    throw new IllegalStateException("Desktop is not supported");
                }
                Desktop.getDesktop().open(output.toFile());
            } catch (Exception e) {
                String message = e.getMessage() == null ? e.getClass().getSimpleName()
                        : e.getMessage();
                Platform.runLater(() -> log.append(LogLevel.ERROR,
                        "Cannot open output folder: " + message));
            }
        });
    }

    private void copyRunCommand() {
        if (lastOutput == null || lastServerName == null || lastServerName.isBlank()) return;
        Path jar = lastOutput.resolve("target").resolve(lastServerName + ".jar");
        String command = "mvn -q package" + System.lineSeparator()
                + "java -jar \"" + jar + "\"";
        ClipboardContent content = new ClipboardContent();
        content.putString(command);
        Clipboard.getSystemClipboard().setContent(content);
        log.append(LogLevel.INFO, "Copied run command to the clipboard.");
    }

    private static PipelineException asPipeline(Throwable error) {
        Throwable current = error;
        while (current != null) {
            if (current instanceof PipelineException pipeline) {
                return pipeline;
            }
            current = current.getCause();
        }
        return null;
    }
}
