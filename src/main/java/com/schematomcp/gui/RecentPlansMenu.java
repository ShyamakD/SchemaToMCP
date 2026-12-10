package com.schematomcp.gui;

import com.schematomcp.history.HistoryEntry;
import com.schematomcp.history.HistoryStore;
import java.nio.file.Path;
import java.util.List;
import java.util.function.Consumer;
import javafx.scene.control.Menu;
import javafx.scene.control.MenuItem;
import javafx.scene.control.SeparatorMenuItem;

/**
 * Builds the "Open recent" menu from the per-user project history.
 */
public final class RecentPlansMenu {

    private RecentPlansMenu() {
    }

    /**
     * Rebuilds the menu items to reflect the current history.
     *
     * @param menu     menu to populate
     * @param openPlan callback invoked with the selected plan path
     */
    public static void populate(Menu menu, Consumer<Path> openPlan) {
        menu.getItems().clear();
        HistoryStore store = HistoryStore.defaultStore();
        List<HistoryEntry> entries = store.load();
        if (entries.isEmpty()) {
            MenuItem empty = new MenuItem("No recent projects");
            empty.setDisable(true);
            menu.getItems().add(empty);
            return;
        }
        for (HistoryEntry entry : entries) {
            String text = entry.label() + "  -  " + entry.outputDir();
            MenuItem item = new MenuItem(text);
            boolean exists = store.planExists(entry);
            item.setDisable(!exists);
            if (exists) {
                item.setOnAction(event -> openPlan.accept(Path.of(entry.planPath())));
            }
            menu.getItems().add(item);
        }
        menu.getItems().add(new SeparatorMenuItem());
        MenuItem clear = new MenuItem("Clear list");
        clear.setOnAction(event -> {
            clearAll(store, entries);
            populate(menu, openPlan);
        });
        menu.getItems().add(clear);
    }

    private static void clearAll(HistoryStore store, List<HistoryEntry> entries) {
        for (HistoryEntry entry : entries) {
            try {
                store.remove(entry.outputDir());
            } catch (Exception ignored) {
                // Best effort; the list will be refreshed on next open.
            }
        }
    }
}
