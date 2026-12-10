package com.schematomcp.history;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

/**
 * Per-user store of recently generated projects.
 *
 * <p>The history is a JSON file with the shape {@code {"version":1,"entries":[...]}}. Reads are
 * forgiving: a missing, empty or damaged file yields an empty list. Writes replace the file
 * atomically so an interrupted run cannot leave a partially written history behind.</p>
 */
public final class HistoryStore {

    private static final int MAX_ENTRIES = 50;
    private static final ObjectMapper MAPPER = new ObjectMapper()
            .enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS)
            .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .disable(DeserializationFeature.FAIL_ON_MISSING_CREATOR_PROPERTIES);

    private final Path homeDir;

    /**
     * Creates a store rooted at the given directory.
     *
     * @param homeDir directory that contains {@code history.json}
     */
    public HistoryStore(Path homeDir) {
        this.homeDir = Objects.requireNonNull(homeDir, "homeDir");
    }

    /**
     * Returns the default store for the current user.
     *
     * @return a store using {@code schematomcp.home} when set, otherwise {@code ~/.schematomcp}
     */
    public static HistoryStore defaultStore() {
        String override = System.getProperty("schematomcp.home");
        if (override != null && !override.isBlank()) {
            return new HistoryStore(Path.of(override));
        }
        String userHome = System.getProperty("user.home");
        return new HistoryStore(userHome == null || userHome.isBlank()
                ? Path.of(".schematomcp") : Path.of(userHome, ".schematomcp"));
    }

    /**
     * Returns the path of the history file.
     *
     * @return {@code homeDir/history.json}
     */
    public Path file() {
        return homeDir.resolve("history.json");
    }

    /**
     * Loads the remembered projects, newest first.
     *
     * @return an immutable list, empty when the file is missing or unreadable
     */
    public List<HistoryEntry> load() {
        try {
            Path file = file();
            if (!Files.isRegularFile(file)) {
                return List.of();
            }
            JsonNode root = MAPPER.readTree(file.toFile());
            if (root == null || !root.isObject()) {
                return List.of();
            }
            JsonNode entries = root.get("entries");
            if (entries == null || !entries.isArray()) {
                return List.of();
            }
            List<HistoryEntry> result = new ArrayList<>();
            for (JsonNode node : entries) {
                try {
                    HistoryEntry entry = MAPPER.treeToValue(node, HistoryEntry.class);
                    if (entry != null) {
                        result.add(entry);
                    }
                } catch (IOException | RuntimeException ignored) {
                    // Skip an unreadable entry; the rest of the history stays usable.
                }
            }
            result.sort(Comparator.comparing(HistoryStore::timestamp).reversed());
            return List.copyOf(result);
        } catch (IOException | RuntimeException ignored) {
            return List.of();
        }
    }

    /**
     * Adds an entry, replacing any earlier entry for the same output directory.
     *
     * @param entry entry to remember
     * @throws IOException when the history file cannot be written
     */
    public void record(HistoryEntry entry) throws IOException {
        Objects.requireNonNull(entry, "entry");
        List<HistoryEntry> entries = new ArrayList<>(load());
        HistoryEntry remembered = withExistingDisplayName(entries, entry);
        entries.removeIf(existing -> existing != null && sameOutputDir(existing.outputDir(), entry.outputDir()));
        entries.add(0, remembered);
        entries.sort(Comparator.comparing(HistoryStore::timestamp).reversed());
        write(entries.size() > MAX_ENTRIES ? entries.subList(0, MAX_ENTRIES) : entries);
    }

    /**
     * Replaces the entry for the given output directory, or adds it when no entry exists yet.
     *
     * <p>Like {@link #record(HistoryEntry)}, a {@code null} display name keeps the value already
     * remembered for the same project so an unrelated update cannot undo a rename.</p>
     *
     * @param entry updated entry
     * @throws IOException when the history file cannot be written
     */
    public void update(HistoryEntry entry) throws IOException {
        Objects.requireNonNull(entry, "entry");
        List<HistoryEntry> entries = new ArrayList<>(load());
        HistoryEntry updated = withExistingDisplayName(entries, entry);
        boolean replaced = false;
        for (int i = 0; i < entries.size(); i++) {
            HistoryEntry existing = entries.get(i);
            if (existing != null && sameOutputDir(existing.outputDir(), entry.outputDir())) {
                entries.set(i, updated);
                replaced = true;
                break;
            }
        }
        if (!replaced) {
            entries.add(0, updated);
        }
        entries.sort(Comparator.comparing(HistoryStore::timestamp).reversed());
        write(entries.size() > MAX_ENTRIES ? entries.subList(0, MAX_ENTRIES) : entries);
    }

    /**
     * Sets the user-chosen display name of a remembered project.
     *
     * <p>The generated server name is not changed. Blank names are stored as {@code null} so the
     * list falls back to the generated name again. Unknown output directories are ignored.</p>
     *
     * @param outputDir   project output directory
     * @param displayName new label, or {@code null}/blank to clear it
     * @throws IOException when the history file cannot be written
     */
    public void rename(String outputDir, String displayName) throws IOException {
        if (outputDir == null) {
            return;
        }
        List<HistoryEntry> entries = new ArrayList<>(load());
        String label = displayName == null || displayName.isBlank() ? null : displayName.trim();
        for (int i = 0; i < entries.size(); i++) {
            HistoryEntry existing = entries.get(i);
            if (existing != null && sameOutputDir(existing.outputDir(), outputDir)) {
                entries.set(i, withDisplayName(existing, label));
                write(entries);
                return;
            }
        }
    }

    /**
     * Removes every entry for an output directory.
     *
     * @param outputDir output directory to forget
     * @throws IOException when the history file cannot be written
     */
    public void remove(String outputDir) throws IOException {
        if (outputDir == null) {
            return;
        }
        List<HistoryEntry> entries = new ArrayList<>(load());
        entries.removeIf(existing -> existing != null && sameOutputDir(existing.outputDir(), outputDir));
        write(entries);
    }

    /**
     * Checks whether the saved plan file of an entry still exists.
     *
     * @param entry history entry to check
     * @return true when the plan is a regular file
     */
    public boolean planExists(HistoryEntry entry) {
        if (entry == null || entry.planPath() == null || entry.planPath().isBlank()) {
            return false;
        }
        try {
            return Files.isRegularFile(Path.of(entry.planPath()));
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    private void write(List<HistoryEntry> entries) throws IOException {
        Files.createDirectories(homeDir);
        Path temp = Files.createTempFile(homeDir, "history-", ".tmp");
        try {
            ObjectNode root = MAPPER.createObjectNode();
            root.put("version", 1);
            ArrayNode array = root.putArray("entries");
            for (HistoryEntry entry : entries) {
                if (entry != null) {
                    array.add(MAPPER.valueToTree(entry));
                }
            }
            MAPPER.writerWithDefaultPrettyPrinter().writeValue(temp.toFile(), root);
            try {
                Files.move(temp, file(), StandardCopyOption.ATOMIC_MOVE,
                        StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException ignored) {
                Files.move(temp, file(), StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    private static HistoryEntry withExistingDisplayName(List<HistoryEntry> entries, HistoryEntry entry) {
        if (entry.displayName() != null && !entry.displayName().isBlank()) {
            return entry;
        }
        for (HistoryEntry existing : entries) {
            if (existing != null && sameOutputDir(existing.outputDir(), entry.outputDir())
                    && existing.displayName() != null && !existing.displayName().isBlank()) {
                return withDisplayName(entry, existing.displayName());
            }
        }
        return entry;
    }

    private static HistoryEntry withDisplayName(HistoryEntry entry, String displayName) {
        return new HistoryEntry(entry.name(), entry.outputDir(), entry.planPath(), entry.jdbcUrl(),
                entry.schema(), entry.user(), entry.toolCount(), entry.generatedAt(), displayName);
    }

    private static Instant timestamp(HistoryEntry entry) {
        if (entry == null || entry.generatedAt() == null) {
            return Instant.MIN;
        }
        try {
            return Instant.parse(entry.generatedAt());
        } catch (DateTimeParseException ignored) {
            return Instant.MIN;
        }
    }

    private static boolean sameOutputDir(String left, String right) {
        if (Objects.equals(left, right)) {
            return true;
        }
        return left != null && right != null && normalized(left).equals(normalized(right));
    }

    private static String normalized(String path) {
        try {
            return Path.of(path).toAbsolutePath().normalize().toString();
        } catch (RuntimeException ignored) {
            return path;
        }
    }
}
