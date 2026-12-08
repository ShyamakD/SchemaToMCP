package com.schematomcp.app;

import com.schematomcp.gui.MainWindow;
import javafx.application.Application;
import javafx.stage.Stage;

/**
 * JavaFX application entry point for SchemaToMCP.
 */
public final class GuiMain extends Application {

    /**
     * Creates the application instance used by the JavaFX launcher.
     */
    public GuiMain() {
    }

    @Override
    public void start(Stage stage) {
        new MainWindow(stage);
    }

    /**
     * Convenience entry point so the class can also be launched directly.
     *
     * @param args command-line arguments
     */
    public static void main(String[] args) {
        launch(args);
    }
}
