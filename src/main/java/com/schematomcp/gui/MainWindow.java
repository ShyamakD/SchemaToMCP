package com.schematomcp.gui;

import com.schematomcp.core.PlanFile;
import com.schematomcp.gui.live.LiveSchemaMonitor;
import com.schematomcp.gui.projects.ProjectsHome;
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
    private final StepBar stepBar;
    private final TestScreen testScreen = new TestScreen();
    private final ProjectsHome projectsHome;
    private final LiveSchemaMonitor liveMonitor;
    private final Button projectsButton = new Button("Projects");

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
        List<String> titles = new ArrayList<>();
        for (WizardScreen screen : screens) {
            titles.add(screen.title());
        }
        this.stepBar = new StepBar(titles);
        this.projectsHome = new ProjectsHome(executor, this::startNewProject,
                this::openPlanPath, () -> runningTask != null);
        this.liveMonitor = new LiveSchemaMonitor(state);
        this.state.requestedTask().addListener((observable, oldTask, task) -> {
            if (task != null) {
                state.requestedTask().set(null);
                if (runningTask == null) {
                    runTask(task);
                }
            }
        });

        stage.setOnShown(event -> liveMonitor.start());
        buildUi();
        stage.setOnCloseRequest(event -> {
            liveMonitor.stop();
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

    /**
     * Shows the wizard screen at the given index.
     *
     * @param index zero-based screen index
     */
    public void showStep(int index) {
        showScreen(index);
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
            // ConnectScreen may not be available yet; use a placeholder until present.
        }
        return new PlaceholderScreen("Connect");
    }

    private void buildUi() {
        stage.setTitle("SchemaToMCP");
        stage.setMinWidth(MIN_WIDTH);
        stage.setMinHeight(MIN_HEIGHT);

        heading.getStyleClass().add("screen-heading");

        root.setTop(buildTop());
        root.setCenter(new VBox());
        root.setBottom(buildBottom());

        Scene scene = new Scene(root, MIN_WIDTH, MIN_HEIGHT);
        var css = MainWindow.class.getResource("/css/app.css");
        if (css != null) {
            scene.getStylesheets().add(css.toExternalForm());
        }
        var projectsCss = MainWindow.class.getResource("/css/projects.css");
        if (projectsCss != null) {
            scene.getStylesheets().add(projectsCss.toExternalForm());
        }
        stage.setScene(scene);
        if (stage.getWidth() < 1280) {
            stage.setWidth(1280);
        }
        if (stage.getHeight() < 800) {
            stage.setHeight(800);
        }
        showHome();
        stage.show();
    }

    private Node buildTop() {
        MenuBar menuBar = buildMenuBar();

        Label mark = new Label("S");
        mark.getStyleClass().add("brand-mark");
        Label brand = new Label("SchemaToMCP");
        brand.getStyleClass().add("brand");

        projectsButton.getStyleClass().add("ghost");
        projectsButton.setOnAction(event -> {
            if (runningTask == null) {
                showHome();
            }
        });

        Region space = new Region();
        HBox.setHgrow(space, Priority.ALWAYS);
        HBox header = new HBox(10, mark, brand, projectsButton, space, stepBar);
        header.getStyleClass().add("top-box");
        header.setAlignment(Pos.CENTER_LEFT);
        header.setPadding(new Insets(14, 24, 14, 24));

        return new VBox(menuBar, header);
    }

    private MenuBar buildMenuBar() {
        MenuItem projects = new MenuItem("Projects");
        projects.setOnAction(event -> {
            if (runningTask == null) {
                showHome();
            }
        });
        MenuItem openPlan = new MenuItem("Open plan...");
        openPlan.setOnAction(event -> openPlanWithChooser());
        Menu openRecent = new Menu("Open recent");
        MenuItem savePlanItem = new MenuItem("Save plan");
        savePlanItem.disableProperty().bind(state.plan().isNull());
        savePlanItem.setOnAction(event -> savePlan());
        MenuItem exit = new MenuItem("Exit");
        exit.setOnAction(event -> {
            liveMonitor.stop();
            testScreen.shutdown();
            executor.shutdownNow();
            stage.close();
        });
        Menu file = new Menu("File", null, projects, openPlan, openRecent, savePlanItem, exit);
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
        cancelButton.getStyleClass().add("danger");
        cancelButton.setVisible(false);
        cancelButton.setManaged(false);
        cancelButton.setOnAction(event -> cancelRunningTask());

        statusLabel.getStyleClass().add("status-label");
        backButton.getStyleClass().add("secondary");
        nextButton.getStyleClass().add("primary");
        nextButton.setMinWidth(110);
        backButton.setOnAction(event -> goBack());
        nextButton.setOnAction(event -> goNext());
        nextButton.setDefaultButton(true);

        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        HBox bar = new HBox(10, statusLabel, liveMonitor.statusNode(), progressBar, spacer,
                cancelButton, backButton, nextButton);
        bar.setAlignment(Pos.CENTER_LEFT);
        bar.setPadding(new Insets(10, 16, 10, 16));

        errorLabel.getStyleClass().add("error-label");
        errorLabel.setWrapText(true);
        errorDetails.setEditable(false);
        errorDetails.setWrapText(true);
        errorDetails.setPrefRowCount(5);
        errorDetailsPane.setExpanded(false);
        errorDetailsPane.getStyleClass().add("error-details");
        errorBox.getStyleClass().add("error-box");
        errorBox.setPadding(new Insets(0, 16, 8, 16));
        errorBox.getChildren().addAll(errorLabel, errorDetailsPane);
        errorBox.setVisible(false);
        errorBox.setManaged(false);

        VBox bottom = new VBox(bar, errorBox);
        bottom.getStyleClass().add("bottom-box");
        return bottom;
    }

    private void startNewProject() {
        if (runningTask != null) {
            return;
        }
        PlanOpener.resetForNewProject(state);
        showScreen(0);
    }

    private void showHome() {
        if (runningTask != null) {
            return;
        }
        clearError();
        statusLabel.textProperty().unbind();
        statusLabel.setText("Ready");
        Node content = projectsHome.content();
        root.setCenter(content);
        BorderPane.setMargin(content, Insets.EMPTY);
        setWizardChromeVisible(false);
        projectsHome.refresh();
    }

    private void setWizardChromeVisible(boolean visible) {
        stepBar.setVisible(visible);
        stepBar.setManaged(visible);
        backButton.setVisible(visible);
        backButton.setManaged(visible);
        nextButton.setVisible(visible);
        nextButton.setManaged(visible);
        nextButton.setDefaultButton(visible);
    }

    private void showScreen(int index) {
        setWizardChromeVisible(true);
        currentIndex = Math.max(0, Math.min(index, screens.size() - 1));
        WizardScreen screen = screens.get(currentIndex);
        heading.setText(switch (currentIndex) {
            case 0 -> "Connect a database";
            case 1 -> "Choose what to expose";
            case 2 -> "Review MCP tools";
            case 3 -> "Generate the server";
            default -> "Test the server";
        });

        Node content = screen.content();
        VBox card = new VBox(16, heading, content);
        card.getStyleClass().add("content-card");
        VBox.setVgrow(content, Priority.ALWAYS);
        root.setCenter(card);
        BorderPane.setMargin(card, new Insets(16));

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
        nextButton.setText(switch (currentIndex) {
            case 0 -> "Inspect schema";
            case 1 -> "Review tools";
            case 2 -> "Continue to generation";
            case 3 -> "Continue to test";
            default -> "Finish";
        });
    }

    private void updateStepBar() {
        stepBar.setCurrent(currentIndex);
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
        int jump = state.jumpAfterTask();
        if (jump >= 0) {
            state.setJumpAfterTask(-1);
            showScreen(jump);
            return;
        }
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
            state.setJumpAfterTask(-1);
            showError("Action failed.", error);
        });
        task.setOnCancelled(event -> {
            cleanupTask();
            state.setJumpAfterTask(-1);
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
