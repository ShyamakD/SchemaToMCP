package com.schematomcp.gui;

import com.schematomcp.core.PlanFile;
import com.schematomcp.gui.screens.GenerateScreen;
import com.schematomcp.gui.screens.SchemaMapScreen;
import com.schematomcp.gui.screens.TestScreen;
import com.schematomcp.gui.screens.ToolMapScreen;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.atomic.AtomicInteger;
import javafx.application.Platform;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.beans.value.ObservableBooleanValue;
import javafx.concurrent.Task;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.Menu;
import javafx.scene.control.MenuBar;
import javafx.scene.control.MenuItem;
import javafx.scene.control.ProgressBar;
import javafx.scene.control.Separator;
import javafx.scene.control.TextArea;
import javafx.scene.control.TitledPane;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.stage.FileChooser;
import javafx.stage.Stage;

/**
 * Main JavaFX shell for the SchemaToMCP wizard.
 *
 * <p>Owns the step bar, navigation, shared executor and progress/error presentation. Screen
 * implementations provide content and optional background work for the Next action.
 */
public final class MainWindow {

    private static final double MIN_WIDTH = 1100;
    private static final double MIN_HEIGHT = 720;

    private final Stage stage;
    private final ExecutorService executor;
    private final WizardState state;
    private final List<WizardScreen> screens;
    private final List<Label> stepLabels = new ArrayList<>();

    private final BorderPane root = new BorderPane();
    private final Label heading = new Label();
    private final Label statusLabel = new Label("Ready");
    private final ProgressBar progressBar = new ProgressBar(0);
    private final Button cancelButton = new Button("Cancel");
    private final Label errorLabel = new Label();
    private final TextArea errorDetails = new TextArea();
    private final TitledPane errorDetailsPane = new TitledPane("Details", errorDetails);
    private final VBox errorBox = new VBox(6);
    private final Button backButton = new Button("Back");
    private final Button nextButton = new Button("Next");
    private final HBox stepBar = new HBox(8);
    private final TestScreen testScreen = new TestScreen();

    private int currentIndex;
    private Task<Void> runningTask;
    private File lastPlanDir;

    /**
     * Creates and shows the main window on the given stage.
     *
     * @param stage primary stage
     * @throws NullPointerException if {@code stage} is {@code null}
     */
    public MainWindow(Stage stage) {
        this.stage = Objects.requireNonNull(stage, "stage");
        this.executor = Executors.newFixedThreadPool(
                Math.max(2, Runtime.getRuntime().availableProcessors()), daemonFactory());
        this.state = new WizardState(executor);
        this.screens = createScreens();

        buildUi();
        showScreen(0);
        stage.setOnCloseRequest(event -> {
            testScreen.shutdown();
            executor.shutdownNow();
        });
    }

    /**
     * Returns the shared wizard state.
     *
     * @return wizard state
     */
    public WizardState state() {
        return state;
    }

    private List<WizardScreen> createScreens() {
        List<WizardScreen> list = new ArrayList<>();
        list.add(loadConnectScreen());
        list.add(new SchemaMapScreen());
        list.add(new ToolMapScreen());
        list.add(new GenerateScreen());
        list.add(testScreen);
        return list;
    }

    private WizardScreen loadConnectScreen() {
        try {
            Class<?> type = Class.forName("com.schematomcp.gui.screens.ConnectScreen");
            Object instance = type.getDeclaredConstructor().newInstance();
            if (instance instanceof WizardScreen screen) {
                return screen;
            }
        } catch (ReflectiveOperationException | RuntimeException ignored) {
            // ConnectScreen is owned by another agent; use a placeholder until present.
        }
        return new PlaceholderScreen("Connect");
    }

    private void buildUi() {
        stage.setTitle("SchemaToMCP");
        stage.setMinWidth(MIN_WIDTH);
        stage.setMinHeight(MIN_HEIGHT);

        root.setTop(buildTop());
        root.setCenter(new VBox());
        root.setBottom(buildBottom());

        Scene scene = new Scene(root, MIN_WIDTH, MIN_HEIGHT);
        var css = MainWindow.class.getResource("/css/app.css");
        if (css != null) {
            scene.getStylesheets().add(css.toExternalForm());
        }
        stage.setScene(scene);
        stage.show();
    }

    private Node buildTop() {
        MenuBar menuBar = buildMenuBar();
        stepBar.setAlignment(Pos.CENTER_LEFT);
        stepBar.setPadding(new Insets(8, 12, 8, 12));
        stepBar.getStyleClass().add("step-bar");
        for (int i = 0; i < screens.size(); i++) {
            if (i > 0) {
                Label arrow = new Label(">");
                arrow.getStyleClass().add("step-arrow");
                stepBar.getChildren().add(arrow);
            }
            Label label = new Label((i + 1) + ". " + screens.get(i).title());
            label.getStyleClass().add("step-label");
            stepLabels.add(label);
            stepBar.getChildren().add(label);
        }
        heading.getStyleClass().add("screen-heading");
        heading.setPadding(new Insets(4, 12, 8, 12));

        VBox top = new VBox(menuBar, stepBar, heading, new Separator());
        top.getStyleClass().add("top-box");
        return top;
    }

    private MenuBar buildMenuBar() {
        MenuItem openPlan = new MenuItem("Open plan...");
        openPlan.setOnAction(event -> openPlanWithChooser());
        Menu openRecent = new Menu("Open recent");
        MenuItem savePlanItem = new MenuItem("Save plan");
        savePlanItem.disableProperty().bind(state.plan().isNull());
        savePlanItem.setOnAction(event -> savePlan());
        MenuItem exit = new MenuItem("Exit");
        exit.setOnAction(event -> {
            testScreen.shutdown();
            executor.shutdownNow();
            stage.close();
        });
        Menu file = new Menu("File", null, openPlan, openRecent, savePlanItem, exit);
        file.setOnShowing(event -> RecentPlansMenu.populate(openRecent, this::openPlanPath));

        MenuItem about = new MenuItem("About");
        about.setOnAction(event -> showAbout());
        Menu help = new Menu("Help", null, about);
        return new MenuBar(file, help);
    }

    private void openPlanWithChooser() {
        clearError();
        FileChooser chooser = new FileChooser();
        chooser.setTitle("Open plan");
        chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("Plan file", "*.json"));
        if (lastPlanDir != null && lastPlanDir.isDirectory()) {
            chooser.setInitialDirectory(lastPlanDir);
        }
        File file = chooser.showOpenDialog(stage);
        if (file == null) {
            return;
        }
        lastPlanDir = file.getParentFile();
        openPlanPath(file.toPath());
    }

    private void openPlanPath(java.nio.file.Path path) {
        if (runningTask != null) {
            showError("Wait for the current action to finish before opening a plan.", null);
            return;
        }
        clearError();
        boolean opened = PlanOpener.open(path, state, message -> showError(message, null));
        if (opened) {
            showScreen(0);
        }
    }

    private void savePlan() {
        clearError();
        var plan = state.plan().get();
        var config = state.config().get();
        if (plan == null || config == null) {
            showError("There is no plan to save.", null);
            return;
        }
        FileChooser chooser = new FileChooser();
        chooser.setTitle("Save plan");
        chooser.setInitialFileName("plan.json");
        chooser.getExtensionFilters().add(
                new FileChooser.ExtensionFilter("Plan file", "*.json"));
        File file = chooser.showSaveDialog(stage);
        if (file == null) {
            return;
        }
        try {
            PlanFile.save(file.toPath(), new PlanFile("1.0", config.jdbcUrl(), config.user(),
                    state.schema().get(), state.selection().get(), plan, state.output().get()));
            statusLabel.textProperty().unbind();
            statusLabel.setText("Plan saved to " + file.getAbsolutePath());
        } catch (IOException e) {
            showError("Could not save plan.", e);
        }
    }

    private Node buildBottom() {
        progressBar.setPrefWidth(260);
        progressBar.setVisible(false);
        progressBar.setManaged(false);
        cancelButton.setVisible(false);
        cancelButton.setManaged(false);
        cancelButton.setOnAction(event -> cancelRunningTask());

        statusLabel.getStyleClass().add("status-label");
        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        HBox progressRow = new HBox(10, statusLabel, spacer, progressBar, cancelButton);
        progressRow.setAlignment(Pos.CENTER_LEFT);
        progressRow.setPadding(new Insets(6, 12, 0, 12));

        errorLabel.getStyleClass().add("error-label");
        errorLabel.setWrapText(true);
        errorDetails.setEditable(false);
        errorDetails.setWrapText(true);
        errorDetails.setPrefRowCount(5);
        errorDetailsPane.setExpanded(false);
        errorDetailsPane.getStyleClass().add("error-details");
        errorBox.getStyleClass().add("error-box");
        errorBox.setPadding(new Insets(8, 12, 0, 12));
        errorBox.getChildren().addAll(errorLabel, errorDetailsPane);
        errorBox.setVisible(false);
        errorBox.setManaged(false);

        backButton.setOnAction(event -> goBack());
        nextButton.setOnAction(event -> goNext());
        nextButton.setDefaultButton(true);
        HBox nav = new HBox(10, backButton, nextButton);
        nav.setAlignment(Pos.CENTER_RIGHT);
        nav.setPadding(new Insets(10, 12, 12, 12));

        VBox bottom = new VBox(progressRow, errorBox, nav);
        bottom.getStyleClass().add("bottom-box");
        return bottom;
    }

    private void showScreen(int index) {
        currentIndex = Math.max(0, Math.min(index, screens.size() - 1));
        WizardScreen screen = screens.get(currentIndex);
        heading.setText(screen.title());
        root.setCenter(screen.content());
        BorderPane.setMargin(root.getCenter(), new Insets(8, 12, 0, 12));
        clearError();
        statusLabel.setText("Ready");
        updateStepBar();
        bindNavigation(screen);
        screen.onEnter(state);
        updateStepBar();
    }

    private void bindNavigation(WizardScreen screen) {
        backButton.disableProperty().unbind();
        nextButton.disableProperty().unbind();
        backButton.setDisable(currentIndex == 0 || runningTask != null);
        ObservableBooleanValue valid = screen.valid() == null ? new SimpleBooleanProperty(true) : screen.valid();
        nextButton.disableProperty().bind(javafx.beans.binding.Bindings.not(valid));
        nextButton.setText(currentIndex == screens.size() - 1 ? "Finish" : "Next");
    }

    private void updateStepBar() {
        for (int i = 0; i < stepLabels.size(); i++) {
            Label label = stepLabels.get(i);
            label.getStyleClass().removeAll("step-current", "step-complete", "step-pending");
            if (i == currentIndex) {
                label.getStyleClass().add("step-current");
            } else if (i < currentIndex) {
                label.getStyleClass().add("step-complete");
            } else {
                label.getStyleClass().add("step-pending");
            }
        }
    }

    private void goBack() {
        if (runningTask != null || currentIndex == 0) {
            return;
        }
        showScreen(currentIndex - 1);
    }

    private void goNext() {
        if (runningTask != null) {
            return;
        }
        WizardScreen screen = screens.get(currentIndex);
        clearError();
        Task<Void> task;
        try {
            task = screen.onNext(state);
        } catch (RuntimeException e) {
            showError("Action failed.", e);
            return;
        }
        if (task == null) {
            advance();
            return;
        }
        runTask(task);
    }

    private void advance() {
        if (currentIndex >= screens.size() - 1) {
            statusLabel.setText("Done");
            return;
        }
        showScreen(currentIndex + 1);
    }

    private void runTask(Task<Void> task) {
        runningTask = task;
        bindNavigation(screens.get(currentIndex));
        backButton.setDisable(true);
        nextButton.disableProperty().unbind();
        nextButton.setDisable(true);

        progressBar.progressProperty().bind(task.progressProperty());
        statusLabel.textProperty().bind(task.messageProperty());
        progressBar.setVisible(true);
        progressBar.setManaged(true);
        cancelButton.setVisible(true);
        cancelButton.setManaged(true);
        cancelButton.setDisable(false);

        task.setOnSucceeded(event -> {
            Throwable error = task.getException();
            cleanupTask();
            if (error != null) {
                showError("Action failed.", error);
            } else {
                advance();
            }
        });
        task.setOnFailed(event -> {
            Throwable error = task.getException();
            cleanupTask();
            showError("Action failed.", error);
        });
        task.setOnCancelled(event -> {
            cleanupTask();
            statusLabel.setText("Cancelled");
        });

        executor.submit(task);
    }

    private void cleanupTask() {
        progressBar.progressProperty().unbind();
        statusLabel.textProperty().unbind();
        progressBar.setVisible(false);
        progressBar.setManaged(false);
        progressBar.setProgress(0);
        cancelButton.setVisible(false);
        cancelButton.setManaged(false);
        cancelButton.setDisable(false);
        runningTask = null;
        bindNavigation(screens.get(currentIndex));
        updateStepBar();
    }

    private void cancelRunningTask() {
        Task<Void> task = runningTask;
        if (task != null) {
            cancelButton.setDisable(true);
            task.cancel(true);
        }
    }

    private void showError(String message, Throwable error) {
        String detail = error == null ? "" : rootCauseMessage(error);
        errorLabel.setText(message + (detail.isBlank() ? "" : " " + detail));
        errorDetails.setText(stackTrace(error));
        errorBox.setVisible(true);
        errorBox.setManaged(true);
        statusLabel.textProperty().unbind();
        statusLabel.setText("Error");
    }

    private void clearError() {
        errorLabel.setText("");
        errorDetails.clear();
        errorBox.setVisible(false);
        errorBox.setManaged(false);
        errorDetailsPane.setExpanded(false);
    }

    private void showAbout() {
        clearError();
        statusLabel.textProperty().unbind();
        statusLabel.setText("SchemaToMCP builds read-only MCP servers from PostgreSQL schemas.");
    }

    private static String rootCauseMessage(Throwable error) {
        Throwable current = error;
        while (current.getCause() != null && current.getCause() != current) {
            current = current.getCause();
        }
        String message = current.getMessage();
        return message == null || message.isBlank() ? current.getClass().getSimpleName() : message;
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

    private static ThreadFactory daemonFactory() {
        AtomicInteger count = new AtomicInteger(1);
        return runnable -> {
            Thread thread = new Thread(runnable, "gui-worker-" + count.getAndIncrement());
            thread.setDaemon(true);
            return thread;
        };
    }

    private static final class PlaceholderScreen implements WizardScreen {
        private final String title;
        private final VBox content;
        private final SimpleBooleanProperty validProperty = new SimpleBooleanProperty(true);

        private PlaceholderScreen(String title) {
            this.title = title;
            Label heading = new Label(title);
            heading.getStyleClass().add("placeholder-title");
            Label body = new Label("Coming soon.");
            body.getStyleClass().add("placeholder-body");
            content = new VBox(10, heading, body);
            content.setPadding(new Insets(24));
        }

        @Override
        public String title() {
            return title;
        }

        @Override
        public Node content() {
            return content;
        }

        @Override
        public ObservableBooleanValue valid() {
            return validProperty;
        }
    }
}
