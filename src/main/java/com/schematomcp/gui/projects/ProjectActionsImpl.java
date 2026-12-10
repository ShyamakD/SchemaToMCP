package com.schematomcp.gui.projects;

import com.schematomcp.history.HistoryEntry;
import com.schematomcp.history.HistoryStore;
import java.awt.Desktop;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Supplier;
import javafx.application.Platform;
import javafx.stage.Window;

/**
 * Implements the project card actions against the history store and platform file manager.
 *
 * <p>Dialogs and file system work are kept out of the view so the home screen only builds
 * controls and refreshes its list.</p>
 */
final class ProjectActionsImpl implements ProjectActions {

    private final HistoryStore history;
    private final ExecutorService executor;
    private final Consumer<Path> openPlan;
    private final BooleanSupplier busy;
    private final ProjectInspector inspector;
    private final Runnable refresh;
    private final Consumer<String> info;
    private final Consumer<String> error;
    private final Supplier<Window> owner;

    /**
     * Creates the action handler.
     *
     * @param history   project history store
     * @param executor  executor for file manager and Trash operations
     * @param openPlan  callback that opens a plan in the wizard
     * @param busy      supplies whether a wizard task is running
     * @param inspector details panel
     * @param refresh   callback that reloads the project list
     * @param info      receives informational status text
     * @param error     receives error status text
     * @param owner     supplies the window used to parent dialogs
     */
    ProjectActionsImpl(HistoryStore history, ExecutorService executor, Consumer<Path> openPlan,
                       BooleanSupplier busy, ProjectInspector inspector, Runnable refresh,
                       Consumer<String> info, Consumer<String> error, Supplier<Window> owner) {
        this.history = history;
        this.executor = executor;
        this.openPlan = openPlan;
        this.busy = busy;
        this.inspector = inspector;
        this.refresh = refresh;
        this.info = info;
        this.error = error;
        this.owner = owner;
    }

    @Override
    public void open(HistoryEntry entry) {
        if (busy.getAsBoolean()) {
            error.accept("Wait for the current action to finish before opening a project.");
            return;
        }
        if (!history.planExists(entry)) {
            error.accept("The project folder for " + entry.label() + " is missing.");
            return;
        }
        Path path = path(entry.planPath());
        if (path == null) {
            error.accept("The project has no valid plan file path.");
            return;
        }
        openPlan.accept(path);
    }

    @Override
    public void inspect(HistoryEntry entry) {
        info.accept("");
        inspector.show(entry);
    }

    @Override
    public void rename(HistoryEntry entry) {
        Optional<String> answer = ProjectDialogs.askRename(owner.get(), entry);
        if (answer.isEmpty()) {
            return;
        }
        String name = answer.get();
        try {
            history.rename(entry.outputDir(), name);
            refresh.run();
            info.accept(name.isBlank() ? "Display name cleared." : "Renamed to " + name + ".");
        } catch (IOException | RuntimeException e) {
            error.accept("Could not rename the project: " + messageOf(e));
        }
    }

    @Override
    public void editConnection(HistoryEntry entry) {
        HistoryEntry updated = ProjectDialogs.editConnection(owner.get(), entry, history);
        if (updated == null) {
            return;
        }
        refresh.run();
        info.accept("Connection updated for " + updated.label() + ".");
    }

    @Override
    public void showInFinder(HistoryEntry entry) {
        Path folder = path(entry.outputDir());
        if (folder == null || !Files.isDirectory(folder)) {
            error.accept("The project folder does not exist.");
            return;
        }
        executor.submit(() -> {
            String problem = null;
            try {
                if (!Desktop.isDesktopSupported()) {
                    problem = "Opening folders is not supported on this system.";
                } else {
                    Desktop desktop = Desktop.getDesktop();
                    if (!desktop.isSupported(Desktop.Action.OPEN)) {
                        problem = "Opening folders is not supported on this system.";
                    } else {
                        desktop.open(folder.toFile());
                    }
                }
            } catch (IOException | RuntimeException e) {
                problem = "Could not open the project folder: " + messageOf(e);
            }
            String failure = problem;
            if (failure != null) {
                Platform.runLater(() -> error.accept(failure));
            }
        });
    }

    @Override
    public void remove(HistoryEntry entry) {
        if (!ProjectDialogs.confirmRemove(owner.get(), entry)) {
            return;
        }
        try {
            history.remove(entry.outputDir());
            refresh.run();
            info.accept("Removed " + entry.label() + " from the list.");
        } catch (IOException | RuntimeException e) {
            error.accept("Could not update the project list: " + messageOf(e));
        }
    }

    @Override
    public void delete(HistoryEntry entry) {
        Path missing = path(entry.outputDir());
        if (missing == null || !Files.exists(missing)) {
            // Nothing on disk to delete: drop the stale entry from the list instead.
            remove(entry);
            return;
        }
        if (!ProjectDialogs.confirmDelete(owner.get(), entry)) {
            return;
        }
        if (!ProjectDialogs.trashSupported()) {
            error.accept("Moving to the Trash is not supported on this system; nothing was deleted.");
            return;
        }
        Path folder = path(entry.outputDir());
        if (folder == null || !Files.exists(folder)) {
            error.accept("The project folder does not exist; nothing was deleted.");
            return;
        }
        info.accept("Moving " + entry.label() + " to the Trash...");
        executor.submit(() -> {
            String problem;
            try {
                problem = ProjectDialogs.moveToTrash(folder) ? null
                        : "The project folder could not be moved to the Trash.";
            } catch (IOException | RuntimeException e) {
                problem = "Could not move the project to the Trash: " + messageOf(e);
            }
            String failure = problem;
            Platform.runLater(() -> finishDelete(entry, failure));
        });
    }

    private void finishDelete(HistoryEntry entry, String failure) {
        if (failure != null) {
            error.accept(failure);
            return;
        }
        String warning = null;
        try {
            history.remove(entry.outputDir());
        } catch (IOException | RuntimeException e) {
            warning = "The folder was moved to the Trash, but the project list could not be"
                    + " updated: " + messageOf(e);
        }
        refresh.run();
        if (warning == null) {
            info.accept("Moved " + entry.label() + " to the Trash.");
        } else {
            error.accept(warning);
        }
    }

    private static Path path(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return Path.of(value);
        } catch (InvalidPathException e) {
            return null;
        }
    }

    private static String messageOf(Throwable error) {
        Throwable current = error;
        while (current.getCause() != null && current.getCause() != current) {
            current = current.getCause();
        }
        String text = current.getMessage();
        return text == null || text.isBlank() ? current.getClass().getSimpleName() : text;
    }
}
