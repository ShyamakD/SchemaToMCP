package com.schematomcp.gui.projects;

import com.schematomcp.history.HistoryEntry;

/**
 * Actions offered by a project card on the projects home screen.
 *
 * <p>The home view implements this interface so each card only knows the history entry it
 * represents and never reaches into the dialogs or the wizard shell directly.</p>
 */
interface ProjectActions {

    /**
     * Opens the project in the wizard.
     *
     * @param entry project to open
     */
    void open(HistoryEntry entry);

    /**
     * Shows the project details panel.
     *
     * @param entry project to inspect
     */
    void inspect(HistoryEntry entry);

    /**
     * Renames the project in the history list.
     *
     * @param entry project to rename
     */
    void rename(HistoryEntry entry);

    /**
     * Edits the remembered connection details of the project.
     *
     * @param entry project to edit
     */
    void editConnection(HistoryEntry entry);

    /**
     * Reveals the project folder in the platform file manager.
     *
     * @param entry project to reveal
     */
    void showInFinder(HistoryEntry entry);

    /**
     * Removes the project from the history list without touching its files.
     *
     * @param entry project to forget
     */
    void remove(HistoryEntry entry);

    /**
     * Moves the project folder to the platform Trash after confirmation.
     *
     * @param entry project to delete
     */
    void delete(HistoryEntry entry);
}
