package com.schematomcp.history;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class HistoryStoreTest {

    private static final String BASE_TIME = "2026-01-01T00:00:00Z";

    @TempDir
    Path tempDir;

    private HistoryStore store() {
        return new HistoryStore(tempDir.resolve("home"));
    }

    private static HistoryEntry entry(String name, String outputDir, int toolCount, int minutesAfterBase) {
        return new HistoryEntry(name, outputDir, outputDir + "/.schematomcp/plan.json",
                "jdbc:postgresql://localhost:5432/shop", "public", "shop", toolCount,
                Instant.parse(BASE_TIME).plusSeconds(minutesAfterBase * 60L).toString(), null);
    }

    @Test
    void loadOnMissingFileReturnsEmpty() {
        assertThat(store().load()).isEmpty();
    }

    @Test
    void recordThenLoadKeepsAllFields() throws Exception {
        String outputDir = tempDir.resolve("shop").toString();
        HistoryEntry original = new HistoryEntry("shop-mcp", outputDir, outputDir + "/.schematomcp/plan.json",
                "jdbc:postgresql://localhost:5432/shop?sslmode=disable", "public", "shop", 9,
                "2026-01-01T00:00:00Z", null);
        store().record(original);

        assertThat(store().load()).containsExactly(original);
    }

    @Test
    void loadReturnsNewestFirst() throws Exception {
        HistoryStore store = store();
        store.record(entry("old", "/tmp/old", 1, 0));
        store.record(entry("new", "/tmp/new", 2, 10));
        store.record(entry("middle", "/tmp/middle", 3, 5));

        assertThat(store.load()).extracting(HistoryEntry::name)
                .containsExactly("new", "middle", "old");
    }

    @Test
    void recordUpsertsByOutputDir() throws Exception {
        HistoryStore store = store();
        store.record(entry("first", "/tmp/project", 3, 0));
        store.record(entry("second", "/tmp/project", 8, 10));

        List<HistoryEntry> loaded = store.load();
        assertThat(loaded).hasSize(1);
        assertThat(loaded.get(0).name()).isEqualTo("second");
        assertThat(loaded.get(0).toolCount()).isEqualTo(8);
    }

    @Test
    void keepsOnlyFiftyNewestEntries() throws Exception {
        HistoryStore store = store();
        for (int i = 0; i < 55; i++) {
            store.record(entry("project-" + i, "/tmp/project-" + i, i, i));
        }

        List<HistoryEntry> loaded = store.load();
        assertThat(loaded).hasSize(50);
        assertThat(loaded.get(0).name()).isEqualTo("project-54");
        assertThat(loaded).extracting(HistoryEntry::name)
                .doesNotContain("project-0", "project-1", "project-2", "project-3", "project-4");
    }

    @Test
    void removeDeletesOnlyMatchingEntry() throws Exception {
        HistoryStore store = store();
        store.record(entry("keep", "/tmp/keep", 1, 0));
        store.record(entry("drop", "/tmp/drop", 2, 10));

        store.remove("/tmp/drop");

        assertThat(store.load()).extracting(HistoryEntry::name).containsExactly("keep");
    }

    @Test
    void corruptFileLoadsEmptyAndCanBeOverwritten() throws Exception {
        HistoryStore store = store();
        Files.createDirectories(store.file().getParent());
        Files.writeString(store.file(), "{not valid json");

        assertThat(store.load()).isEmpty();

        store.record(entry("fresh", "/tmp/fresh", 4, 0));
        assertThat(store.load()).extracting(HistoryEntry::name).containsExactly("fresh");
    }

    @Test
    void fromSanitizesJdbcUrlAndDerivesPlanPath() {
        Path outputDir = tempDir.resolve("generated");

        HistoryEntry entry = HistoryEntry.from("shop-mcp", outputDir,
                "jdbc:postgresql://user:secret@localhost:5432/shop?password=secret&sslmode=disable",
                "public", "shop", 7);

        assertThat(entry.jdbcUrl()).isEqualTo("jdbc:postgresql://localhost:5432/shop?sslmode=disable");
        assertThat(entry.jdbcUrl()).doesNotContain("secret");
        assertThat(entry.name()).isEqualTo("shop-mcp");
        assertThat(entry.outputDir()).isEqualTo(outputDir.toAbsolutePath().normalize().toString());
        assertThat(entry.planPath()).isEqualTo(outputDir.toAbsolutePath().normalize()
                .resolve(".schematomcp").resolve("plan.json").toString());
        assertThat(entry.schema()).isEqualTo("public");
        assertThat(entry.user()).isEqualTo("shop");
        assertThat(entry.toolCount()).isEqualTo(7);
        assertThat(Instant.parse(entry.generatedAt())).isNotNull();
    }

    @Test
    void planExistsOnlyWhenPlanFileExists() throws Exception {
        HistoryStore store = store();
        HistoryEntry entry = HistoryEntry.from("shop-mcp", tempDir.resolve("project"),
                "jdbc:postgresql://localhost/shop", "public", "shop", 1);

        assertThat(store.planExists(entry)).isFalse();

        Path plan = Path.of(entry.planPath());
        Files.createDirectories(plan.getParent());
        Files.writeString(plan, "{}");

        assertThat(store.planExists(entry)).isTrue();
    }

    @Test
    void defaultStoreHonoursHomeProperty() {
        Path home = tempDir.resolve("custom-home");
        String previous = System.getProperty("schematomcp.home");
        try {
            System.setProperty("schematomcp.home", home.toString());
            assertThat(HistoryStore.defaultStore().file()).isEqualTo(home.resolve("history.json"));
        } finally {
            if (previous == null) System.clearProperty("schematomcp.home");
            else System.setProperty("schematomcp.home", previous);
        }
    }

    @Test
    void historyWithoutDisplayNameStillLoads() throws Exception {
        HistoryStore store = store();
        Files.createDirectories(store.file().getParent());
        Files.writeString(store.file(), """
                {"version":1,"entries":[{"name":"legacy","outputDir":"/tmp/legacy",
                "planPath":"/tmp/legacy/.schematomcp/plan.json",
                "jdbcUrl":"jdbc:postgresql://localhost:5432/shop","schema":"public",
                "user":"shop","toolCount":2,"generatedAt":"2026-01-01T00:00:00Z"}]}
                """);

        List<HistoryEntry> loaded = store.load();
        assertThat(loaded).hasSize(1);
        assertThat(loaded.get(0).displayName()).isNull();
        assertThat(loaded.get(0).label()).isEqualTo("legacy");
    }

    @Test
    void renameKeepsDisplayNameAcrossRegeneration() throws Exception {
        HistoryStore store = store();
        store.record(entry("shop-mcp", "/tmp/shop", 3, 0));
        store.rename("/tmp/shop", "My shop");

        assertThat(store.load()).extracting(HistoryEntry::label).containsExactly("My shop");

        store.record(entry("shop-mcp", "/tmp/shop", 8, 10));

        List<HistoryEntry> loaded = store.load();
        assertThat(loaded).hasSize(1);
        assertThat(loaded.get(0).name()).isEqualTo("shop-mcp");
        assertThat(loaded.get(0).label()).isEqualTo("My shop");
        assertThat(loaded.get(0).toolCount()).isEqualTo(8);
    }

    @Test
    void updateKeepsDisplayNameAcrossConnectionEdit() throws Exception {
        HistoryStore store = store();
        store.record(entry("shop-mcp", "/tmp/shop", 3, 0));
        store.rename("/tmp/shop", "My shop");

        store.update(new HistoryEntry("shop-mcp", "/tmp/shop",
                "/tmp/shop/.schematomcp/plan.json", "jdbc:postgresql://localhost:5433/shop",
                "public", "other", 3, BASE_TIME, null));

        List<HistoryEntry> loaded = store.load();
        assertThat(loaded).hasSize(1);
        assertThat(loaded.get(0).label()).isEqualTo("My shop");
        assertThat(loaded.get(0).jdbcUrl()).isEqualTo("jdbc:postgresql://localhost:5433/shop");
        assertThat(loaded.get(0).user()).isEqualTo("other");
    }

    @Test
    void blankRenameFallsBackToGeneratedName() throws Exception {
        HistoryStore store = store();
        store.record(entry("shop-mcp", "/tmp/shop", 3, 0));
        store.rename("/tmp/shop", "Renamed");
        store.rename("/tmp/shop", "  ");

        assertThat(store.load()).extracting(HistoryEntry::label).containsExactly("shop-mcp");
    }
}
