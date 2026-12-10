package com.schematomcp.gui.screens;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.schematomcp.core.OutputOptions;
import com.schematomcp.db.ConnectionConfig;
import com.schematomcp.gui.WizardScreen;
import com.schematomcp.gui.WizardState;
import com.schematomcp.testclient.McpTestClient;
import com.schematomcp.testclient.ServerProcess;
import com.schematomcp.testclient.ToolInfo;
import java.nio.file.Path;
import java.util.List;
import javafx.application.Platform;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.beans.value.ChangeListener;
import javafx.beans.value.ObservableBooleanValue;
import javafx.collections.FXCollections;
import javafx.geometry.Insets;
import javafx.geometry.Orientation;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.Separator;
import javafx.scene.control.SplitPane;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.scene.paint.Color;
import javafx.scene.shape.Circle;
import javafx.util.StringConverter;

/**
 * Test screen: starts the generated MCP server, lists its tools and calls them over HTTP.
 *
 * <p>Startup and tool calls run on the shared executor; UI updates are marshalled back to the
 * JavaFX application thread and failures are shown as short, friendly messages.</p>
 */
public final class TestScreen implements WizardScreen {

    private static final Color STOPPED = Color.web("#98a2b3");
    private static final Color STARTING = Color.web("#f79009");
    private static final Color RUNNING = Color.web("#12b76a");

    private final BorderPane root = new BorderPane();
    private final SimpleBooleanProperty valid = new SimpleBooleanProperty(true);
    private final Button startButton = new Button("Start server");
    private final Button stopButton = new Button("Stop server");
    private final Button callButton = new Button("Call tool");
    private final Circle statusDot = new Circle(6);
    private final Label statusLabel = new Label("Stopped");
    private final Label outputLabel = new Label();
    private final Label messageLabel = new Label();
    private final ComboBox<ToolInfo> toolCombo = new ComboBox<>();
    private final ToolInputForm inputForm = new ToolInputForm();
    private final ServerLogView log = new ServerLogView();
    private final ExchangeView exchangeView = new ExchangeView();
    private final ServerSession session;
    private final ChangeListener<Number> regenerationListener = (obs, oldValue, newValue) ->
            restartAfterLiveRegeneration();

    private WizardState state;
    private WizardState observedState;
    private boolean calling;
    private boolean outputAvailable;
    private boolean restartForLiveUpdate;

    /**
     * Creates the Test screen and its controls.
     */
    public TestScreen() {
        session = new ServerSession(log.consumer(), new SessionListener());
        startButton.setOnAction(event -> startServer());
        stopButton.setOnAction(event -> stopServer());
        callButton.setOnAction(event -> callTool());
        statusDot.setFill(STOPPED);
        statusLabel.getStyleClass().addAll("test-status", "chip", "chip-neutral");
        messageLabel.setWrapText(true);
        outputLabel.setWrapText(true);
        toolCombo.setConverter(new StringConverter<>() {
            @Override
            public String toString(ToolInfo tool) {
                return tool == null ? "" : tool.name();
            }

            @Override
            public ToolInfo fromString(String value) {
                return null;
            }
        });
        toolCombo.valueProperty().addListener((obs, oldValue, newValue) -> {
            if (newValue == null) {
                inputForm.clear();
            } else {
                inputForm.show(newValue);
            }
            updateControls();
        });
        root.setTop(buildTop());
        root.setCenter(buildCenter());
        showMessage("", false);
        updateControls();
    }

    @Override
    public String title() {
        return "Test";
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
        if (observedState != state) {
            if (observedState != null) {
                observedState.regenerated().removeListener(regenerationListener);
            }
            state.regenerated().addListener(regenerationListener);
            observedState = state;
        }
        this.state = state;
        refreshOutput();
    }

    /**
     * Stops the generated server, if any. Safe to call from the window close path and repeatedly.
     */
    public void shutdown() {
        session.shutdown();
    }

    private Node buildTop() {
        startButton.getStyleClass().add("primary");
        stopButton.getStyleClass().add("danger");
        callButton.getStyleClass().add("primary");
        outputLabel.getStyleClass().add("hint");

        HBox toolbar = new HBox(12, startButton, stopButton,
                new Separator(Orientation.VERTICAL), statusDot, statusLabel);
        toolbar.setAlignment(Pos.CENTER_LEFT);
        toolbar.getStyleClass().addAll("test-toolbar", "toolbar");
        messageLabel.getStyleClass().add("test-message");
        VBox top = new VBox(12, toolbar, outputLabel, messageLabel);
        top.setPadding(new Insets(0, 0, 12, 0));
        return top;
    }

    private Node buildCenter() {
        SplitPane split = new SplitPane(log, buildToolArea());
        split.setOrientation(Orientation.VERTICAL);
        split.setDividerPositions(0.28);
        return split;
    }

    private Node buildToolArea() {
        VBox toolBox = new VBox(8, sectionTitle("Tool"), toolCombo);
        toolCombo.setMaxWidth(Double.MAX_VALUE);
        HBox toolRow = new HBox(12, toolBox, callButton);
        toolRow.setAlignment(Pos.BOTTOM_LEFT);
        HBox.setHgrow(toolBox, Priority.ALWAYS);
        VBox formBox = new VBox(8, sectionTitle("Arguments"), inputForm.node());
        VBox content = new VBox(12, toolRow, formBox, sectionTitle("Exchange"), exchangeView);
        content.setPadding(new Insets(16, 4, 8, 0));
        ScrollPane scroll = new ScrollPane(content);
        scroll.setFitToWidth(true);
        scroll.setMinHeight(220);
        return scroll;
    }

    private void refreshOutput() {
        OutputOptions output = state == null ? null : state.output().get();
        String dir = output == null ? null : output.outputDir();
        boolean hasConfig = state != null && state.config().get() != null;
        outputAvailable = dir != null && !dir.isBlank() && hasConfig;
        outputLabel.setText(dir == null || dir.isBlank()
                ? "No output folder yet." : "Output folder: " + dir);
        if (!outputAvailable && !session.isRunning() && !session.isStarting()) {
            showMessage(hasConfig
                    ? "Generate the server first, then return to this screen."
                    : "Connect to a database first.", false);
        }
        updateControls();
    }

    private void updateControls() {
        if (!Platform.isFxApplicationThread()) {
            return;
        }
        boolean running = session.isRunning();
        boolean busy = session.isStarting() || calling;
        startButton.setDisable(running || session.isStarting() || !outputAvailable);
        stopButton.setDisable(!running || session.isStarting());
        toolCombo.setDisable(!running || busy);
        callButton.setDisable(!running || busy || toolCombo.getValue() == null);
        inputForm.node().setDisable(!running || busy);
    }

    private void startServer() {
        if (state == null) {
            return;
        }
        OutputOptions output = state.output().get();
        ConnectionConfig config = state.config().get();
        if (output == null || output.outputDir() == null || output.outputDir().isBlank()
                || config == null) {
            refreshOutput();
            return;
        }
        log.clear();
        exchangeView.clear();
        showMessage("", false);
        session.start(state.executor(), Path.of(output.outputDir()), output.javaPackage(), config);
    }

    private void stopServer() {
        session.stopAsync();
        showMessage("Server stopped.", false);
    }

    private void restartAfterLiveRegeneration() {
        if (state == null || !session.isRunning()) {
            return;
        }
        OutputOptions output = state.output().get();
        ConnectionConfig config = state.config().get();
        if (output == null || output.outputDir() == null || output.outputDir().isBlank()
                || config == null) {
            return;
        }
        restartForLiveUpdate = true;
        session.stopAsync();
        session.start(state.executor(), Path.of(output.outputDir()), output.javaPackage(), config);
    }

    private void callTool() {
        McpTestClient current = session.client();
        ToolInfo tool = toolCombo.getValue();
        if (current == null || tool == null || calling) {
            return;
        }
        ObjectNode arguments;
        try {
            arguments = inputForm.arguments();
        } catch (IllegalArgumentException e) {
            showMessage(e.getMessage(), true);
            return;
        }
        calling = true;
        showMessage("", false);
        updateControls();
        current.callTool(tool.name(), arguments).whenComplete((exchange, error) ->
                Platform.runLater(() -> {
                    calling = false;
                    if (error != null) {
                        showMessage("Tool call failed: " + ServerSession.friendly(error), true);
                    } else {
                        exchangeView.show(exchange);
                    }
                    updateControls();
                }));
    }

    private void setStatus(Color color, String text) {
        statusDot.setFill(color);
        statusLabel.setText(text);
        String variant = color == RUNNING ? "chip-success"
                : color == STARTING ? "chip-warning" : "chip-neutral";
        statusLabel.getStyleClass().removeAll("chip", "chip-success", "chip-warning",
                "chip-danger", "chip-info", "chip-neutral");
        statusLabel.getStyleClass().add("chip");
        statusLabel.getStyleClass().add(variant);
    }

    private void showMessage(String text, boolean error) {
        messageLabel.setText(text == null ? "" : text);
        messageLabel.getStyleClass().removeAll("test-message", "test-message-error");
        messageLabel.getStyleClass().add(error ? "test-message-error" : "test-message");
    }

    private static Label sectionTitle(String text) {
        Label label = new Label(text);
        label.getStyleClass().add("section-title");
        return label;
    }

    private final class SessionListener implements ServerSession.Listener {

        @Override
        public void onStarting() {
            setStatus(STARTING, "Starting...");
            updateControls();
        }

        @Override
        public void onStarted(ServerProcess server, McpTestClient client, List<ToolInfo> tools) {
            toolCombo.setItems(FXCollections.observableArrayList(tools));
            if (!tools.isEmpty()) {
                toolCombo.getSelectionModel().selectFirst();
            }
            setStatus(RUNNING, "Running on port " + server.port());
            if (restartForLiveUpdate) {
                restartForLiveUpdate = false;
                showMessage("Server restarted with the updated tools", false);
            } else {
                showMessage(tools.isEmpty()
                        ? "The server is running but exposes no tools."
                        : "Server running with " + tools.size() + " tool(s).", false);
            }
            updateControls();
        }

        @Override
        public void onFailed(String message) {
            restartForLiveUpdate = false;
            setStatus(STOPPED, "Stopped");
            showMessage("Could not start the server: " + message, true);
            updateControls();
        }

        @Override
        public void onStopped() {
            toolCombo.getItems().clear();
            inputForm.clear();
            exchangeView.clear();
            setStatus(STOPPED, "Stopped");
            updateControls();
        }
    }
}
