package com.schematomcp.gui;

import com.schematomcp.core.OutputOptions;
import com.schematomcp.core.PlanFile;
import java.nio.file.Path;
import java.util.Objects;
import java.util.function.Consumer;

/**
 * Opens a saved plan file and prepares wizard state for reopening the project.
 */
public final class PlanOpener {

    private PlanOpener() {
    }

    /**
     * Clears every piece of wizard state so the user can start a new project.
     *
     * <p>This mirrors the reset performed before a saved plan is restored, and additionally
     * clears the connection, schema, output options and pending navigation jump.</p>
     *
     * @param state shared wizard state
     * @throws NullPointerException if {@code state} is {@code null}
     */
    public static void resetForNewProject(WizardState state) {
        Objects.requireNonNull(state, "state must not be null");
        state.config().set(null);
        state.schemas().clear();
        state.schema().set(null);
        state.model().set(null);
        state.selection().set(null);
        state.plan().set(null);
        state.result().set(null);
        state.output().set(null);
        state.drift().set(null);
        state.notice().set(null);
        state.restore().set(null);
        state.setJumpAfterTask(-1);
    }

    /**
     * Loads a plan file and applies it to the wizard state.
     *
     * <p>On success downstream state is cleared and the loaded plan is stored in
     * {@link WizardState#restore()} so the connect screen can prefill settings.
     *
     * @param planFile  path to the plan JSON file
     * @param state     shared wizard state
     * @param errorSink receives a friendly error message on failure
     * @return {@code true} when the plan was loaded and applied
     */
    public static boolean open(Path planFile, WizardState state, Consumer<String> errorSink) {
        Objects.requireNonNull(state, "state must not be null");
        Objects.requireNonNull(errorSink, "errorSink must not be null");
        if (planFile == null) {
            errorSink.accept("No plan file was selected.");
            return false;
        }
        PlanFile loaded;
        try {
            loaded = PlanFile.load(planFile);
        } catch (Exception e) {
            String name = planFile.getFileName() == null ? planFile.toString()
                    : planFile.getFileName().toString();
            String reason = rootMessage(e);
            if (reason != null && reason.contains("Operation not permitted")) {
                reason += ". macOS is blocking access to this folder: allow the app that"
                        + " started SchemaToMCP (for example Terminal) under System Settings >"
                        + " Privacy & Security > Files and Folders";
            }
            errorSink.accept("Could not open plan \"" + name + "\": " + reason);
            return false;
        }
        loaded = withRememberedConnection(planFile, loaded);
        loaded = withProjectDirectory(planFile, loaded);
        state.model().set(null);
        state.selection().set(null);
        state.plan().set(null);
        state.result().set(null);
        state.drift().set(null);
        state.notice().set(null);
        state.restore().set(loaded);
        return true;
    }

    /**
     * Generated plan files carry no connection details, so take the URL, user and schema from the
     * history entry recorded when the project was generated.
     */
    private static PlanFile withRememberedConnection(Path planFile, PlanFile loaded) {
        boolean missing = loaded.jdbcUrl() == null || loaded.jdbcUrl().isBlank()
                || loaded.user() == null || loaded.user().isBlank();
        if (!missing) {
            return loaded;
        }
        try {
            Path wanted = planFile.toAbsolutePath().normalize();
            for (var entry : com.schematomcp.history.HistoryStore.defaultStore().load()) {
                if (entry.planPath() != null
                        && Path.of(entry.planPath()).toAbsolutePath().normalize().equals(wanted)) {
                    return new PlanFile(loaded.specVersion(), entry.jdbcUrl(), entry.user(),
                            blankTo(loaded.schema(), entry.schema()), loaded.selection(),
                            loaded.plan(), loaded.output());
                }
            }
        } catch (RuntimeException ignored) {
            return loaded;
        }
        return loaded;
    }

    /**
     * Rebuilds the loaded output options so they carry the project directory.
     *
     * <p>Generated projects keep their plan in {@code <project>/.schematomcp/plan.json}, so the
     * project directory is the parent of the containing {@code .schematomcp} folder. A plan opened
     * from anywhere else keeps the directory saved in the file when one is present.</p>
     */
    private static PlanFile withProjectDirectory(Path planFile, PlanFile loaded) {
        String projectDir = projectDirectory(planFile, loaded);
        OutputOptions current = loaded.output();
        String serverName = current == null ? null : current.serverName();
        String javaPackage = current == null ? null : current.javaPackage();
        if (current == null && loaded.plan() != null) {
            serverName = loaded.plan().serverName();
            javaPackage = loaded.plan().javaPackage();
        }
        String groupId = current == null ? null : current.groupId();
        boolean overwrite = current != null && current.overwrite();
        return new PlanFile(loaded.specVersion(), loaded.jdbcUrl(), loaded.user(), loaded.schema(),
                loaded.selection(), loaded.plan(),
                new OutputOptions(projectDir, serverName, javaPackage, groupId, overwrite));
    }

    private static String projectDirectory(Path planFile, PlanFile loaded) {
        Path absolute = planFile.toAbsolutePath().normalize();
        Path parent = absolute.getParent();
        if (parent != null && parent.getFileName() != null
                && ".schematomcp".equals(parent.getFileName().toString())) {
            Path project = parent.getParent();
            if (project != null) {
                return project.toString();
            }
        }
        OutputOptions output = loaded.output();
        if (output != null && output.outputDir() != null && !output.outputDir().isBlank()) {
            return output.outputDir();
        }
        return output == null ? null : output.outputDir();
    }

    private static String blankTo(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value;
    }

    private static String rootMessage(Throwable error) {
        Throwable current = error;
        while (current.getCause() != null && current.getCause() != current) {
            current = current.getCause();
        }
        String message = current.getMessage();
        return (message == null || message.isBlank())
                ? current.getClass().getSimpleName() : message;
    }
}
