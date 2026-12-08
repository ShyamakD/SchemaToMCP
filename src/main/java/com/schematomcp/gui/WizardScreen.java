package com.schematomcp.gui;

import javafx.beans.value.ObservableBooleanValue;
import javafx.concurrent.Task;
import javafx.scene.Node;

/**
 * One screen in the five-step generation wizard.
 *
 * <p>Implementations provide a title, content node and validity state. The shell calls
 * {@link #onEnter(WizardState)} each time the screen becomes active and, when the user
 * presses Next, runs {@link #onNext(WizardState)} on the shared executor before advancing.
 */
public interface WizardScreen {

    /**
     * Returns the short title shown in the step bar and heading.
     *
     * @return the screen title
     */
    String title();

    /**
     * Returns the root JavaFX node for this screen.
     *
     * @return the screen content
     */
    Node content();

    /**
     * Returns an observable flag indicating whether the screen is ready to advance.
     *
     * @return validity observable; {@code true} enables Next
     */
    ObservableBooleanValue valid();

    /**
     * Called each time the screen is shown by the shell.
     *
     * @param state shared wizard state
     */
    default void onEnter(WizardState state) {
    }

    /**
     * Returns work to run on the shared executor when the user presses Next.
     *
     * <p>The shell binds progress and status to the task, offers cancellation, advances on
     * success and shows the exception on failure. Returning {@code null} advances immediately.
     *
     * @param state shared wizard state
     * @return a task to execute, or {@code null} for no background work
     */
    default Task<Void> onNext(WizardState state) {
        return null;
    }
}
