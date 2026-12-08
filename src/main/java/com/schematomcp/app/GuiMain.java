package com.schematomcp.app;

import javafx.application.Application;
import javafx.scene.Scene;
import javafx.scene.layout.StackPane;
import javafx.stage.Stage;

/**
 * JavaFX application shell. For this milestone it only shows an empty window; later
 * milestones plug the five-screen workflow into the scene.
 */
public final class GuiMain extends Application {

    private static final double MIN_WIDTH = 1100;
    private static final double MIN_HEIGHT = 720;

    @Override
    public void start(Stage stage) {
        stage.setTitle("SchemaToMCP");
        stage.setMinWidth(MIN_WIDTH);
        stage.setMinHeight(MIN_HEIGHT);

        Scene scene = new Scene(new StackPane(), MIN_WIDTH, MIN_HEIGHT);
        stage.setScene(scene);
        stage.show();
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
