package com.schematomcp;

import com.schematomcp.app.CliMain;
import com.schematomcp.app.GuiMain;
import javafx.application.Application;

import java.util.Arrays;

/**
 * Entry point for SchemaToMCP.
 *
 * <p>This class deliberately does not extend {@link javafx.application.Application} so that
 * the shaded executable jar can start correctly from the classpath (avoiding the
 * "JavaFX runtime components are missing" error). It dispatches to the headless CLI when
 * {@code --cli} is present and otherwise launches the JavaFX GUI.</p>
 */
public final class Launcher {

    private Launcher() {
    }

    /**
     * Program entry point.
     *
     * @param args command-line arguments
     */
    public static void main(String[] args) {
        if (Arrays.asList(args).contains("--cli")) {
            System.exit(CliMain.run(args));
        } else {
            Application.launch(GuiMain.class, args);
        }
    }
}
