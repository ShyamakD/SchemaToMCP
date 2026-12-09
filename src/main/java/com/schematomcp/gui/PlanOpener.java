package com.schematomcp.gui;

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
        final PlanFile loaded;
        try {
            loaded = PlanFile.load(planFile);
        } catch (Exception e) {
            String name = planFile.getFileName() == null ? planFile.toString()
                    : planFile.getFileName().toString();
            errorSink.accept("Could not open plan \"" + name + "\": " + rootMessage(e));
            return false;
        }
        state.model().set(null);
        state.selection().set(null);
        state.plan().set(null);
        state.result().set(null);
        state.notice().set(null);
        state.restore().set(loaded);
        return true;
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
