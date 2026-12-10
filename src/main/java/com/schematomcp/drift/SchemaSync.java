package com.schematomcp.drift;

import com.schematomcp.ai.DescriptionEnhancer;
import com.schematomcp.core.CancellationToken;
import com.schematomcp.core.GenerationPipeline;
import com.schematomcp.core.GenerationRequest;
import com.schematomcp.core.GenerationResult;
import com.schematomcp.core.LogLevel;
import com.schematomcp.core.OutputOptions;
import com.schematomcp.core.PipelineException;
import com.schematomcp.core.PlanFile;
import com.schematomcp.core.ProgressListener;
import com.schematomcp.core.SchemaSnapshot;
import com.schematomcp.core.Stage;
import com.schematomcp.db.ConnectionConfig;
import com.schematomcp.model.SchemaModel;
import com.schematomcp.model.TableInfo;
import com.schematomcp.model.ToolDef;
import com.schematomcp.model.ToolPlan;
import com.schematomcp.plan.PlanRestorer;
import com.schematomcp.plan.PlannerOptions;
import com.schematomcp.plan.Selection;
import com.schematomcp.plan.TableSelection;
import com.schematomcp.plan.ToolPlanner;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Synchronizes a generated project with the current database schema.
 */
public final class SchemaSync {

    private final ConnectionConfig config;
    private final DescriptionEnhancer enhancer;

    /**
     * Creates a syncer.
     *
     * @param config   database connection config
     * @param enhancer optional description enhancer
     */
    public SchemaSync(ConnectionConfig config, DescriptionEnhancer enhancer) {
        this.config = config;
        this.enhancer = enhancer;
    }

    /**
     * Result of a sync run.
     *
     * @param report       drift report used to decide sync
     * @param generation   generation result when changes were applied, else {@code null}
     * @param addedTools   tool names added by restore/generation plan update
     * @param removedTools tool names removed by restore/generation plan update
     * @param newTables    tables auto-exposed because they were new in live schema
     */
    public record Result(DriftReport report, GenerationResult generation, List<String> addedTools,
                         List<String> removedTools, List<String> newTables) {
        /**
         * Normalizes lists and indicates whether generation happened.
         */
        public Result {
            addedTools = addedTools == null ? List.of() : List.copyOf(addedTools);
            removedTools = removedTools == null ? List.of() : List.copyOf(removedTools);
            newTables = newTables == null ? List.of() : List.copyOf(newTables);
        }

        /**
         * @return {@code true} if a regeneration happened
         */
        public boolean changed() {
            return generation != null;
        }
    }

    /**
     * Runs drift check and regenerates the project if drift exists.
     *
     * @param projectDir project directory
     * @param listener   progress listener
     * @param token      cancellation token
     * @return sync result
     * @throws PipelineException on failure
     */
    public Result sync(Path projectDir, ProgressListener listener, CancellationToken token)
            throws PipelineException {
        ProgressListener progress = listener == null ? ProgressListener.NOOP : listener;
        CancellationToken cancel = token == null ? new CancellationToken() : token;
        DriftChecker checker = new DriftChecker(config);
        DriftChecker.Result checked = checker.check(projectDir, progress, cancel);
        if (!checked.report().hasDrift()) {
            return new Result(checked.report(), null, List.of(), List.of(), List.of());
        }
        PlanFile planFile = checked.plan();
        SchemaModel live = checked.live();
        Optional<SchemaModel> snapshot;
        try {
            snapshot = SchemaSnapshot.loadIfPresent(projectDir);
        } catch (IOException e) {
            throw new PipelineException(Stage.INTROSPECT, GenerationPipeline.EXIT_IO,
                    "Cannot read " + SchemaSnapshot.PATH + ": " + e.getMessage(), e);
        }
        Selection savedSelection = planFile.selection();
        Selection newSelection = buildSelection(savedSelection, live, snapshot);
        List<String> newTables = new ArrayList<>();
        if (snapshot.isPresent()) {
            Set<String> knownTables = new LinkedHashSet<>(liveTableNames(snapshot.get()));
            for (String t : liveTableNames(live)) {
                if (!knownTables.contains(t)) {
                    newTables.add(t);
                }
            }
        } else {
            Set<String> usedTables = tablesUsedByPlan(planFile.plan());
            for (String t : liveTableNames(live)) {
                if (!usedTables.contains(t)) {
                    newTables.add(t);
                }
            }
        }
        String serverName = planFile.plan() == null ? "mcp-server" : planFile.plan().serverName();
        String javaPackage = planFile.plan() == null ? "mcpserver" : planFile.plan().javaPackage();
        PlannerOptions options = new PlannerOptions(serverName, javaPackage);
        ToolPlan fresh = ToolPlanner.plan(live, newSelection, options);
        PlanRestorer.Restored restored = PlanRestorer.restore(fresh, planFile.plan());
        OutputOptions out = planFile.output();
        OutputOptions out2;
        if (out == null) {
            out2 = new OutputOptions(projectDir.toAbsolutePath().normalize().toString(),
                    serverName, javaPackage, "com.example", true);
        } else {
            out2 = new OutputOptions(projectDir.toAbsolutePath().normalize().toString(),
                    out.serverName(), out.javaPackage(), out.groupId(), true);
        }
        GenerationRequest request = new GenerationRequest(config, planFile.schema(),
                newSelection, options, out2, false);
        GenerationPipeline pipeline = enhancer == null
                ? new GenerationPipeline() : GenerationPipeline.withEnhancer(enhancer);
        GenerationResult gen = pipeline.generate(request, live, restored.plan(), progress, cancel);
        progress.log(LogLevel.INFO,
                "Synced: +" + restored.added().size() + " tools, -"
                        + restored.missing().size() + " tools, "
                        + newTables.size() + " new table(s).");
        return new Result(checked.report(), gen, restored.added(), restored.missing(), newTables);
    }

    private static Selection buildSelection(Selection saved, SchemaModel live,
                                            Optional<SchemaModel> snapshot) {
        Map<String, Set<String>> snapshotColumns = snapshotColumns(snapshot);
        Map<String, TableSelection> tables = new LinkedHashMap<>();
        Set<String> liveNames = new LinkedHashSet<>(liveTableNames(live));
        if (saved != null && saved.tables() != null) {
            for (Map.Entry<String, TableSelection> e : saved.tables().entrySet()) {
                String tName = e.getKey();
                if (!liveNames.contains(tName)) {
                    continue;
                }
                TableInfo tInfo = findTable(live, tName);
                if (tInfo == null) {
                    continue;
                }
                Set<String> liveCols = columnNames(tInfo);
                Set<String> savedHidden = e.getValue().hiddenColumns() == null
                        ? Set.of() : e.getValue().hiddenColumns();
                Set<String> hidden = new LinkedHashSet<>();
                for (String h : savedHidden) {
                    if (liveCols.contains(h)) {
                        hidden.add(h);
                    }
                }
                Set<String> extra = new LinkedHashSet<>();
                if (e.getValue().extraFilterColumns() != null) {
                    for (String f : e.getValue().extraFilterColumns()) {
                        if (liveCols.contains(f)) {
                            extra.add(f);
                        }
                    }
                }
                Set<String> snapshotCols = snapshotColumns.get(tName);
                if (snapshotCols != null) {
                    for (String col : liveCols) {
                        if (Selection.isSensitive(col)
                                && !snapshotCols.contains(col)
                                && !savedHidden.contains(col)) {
                            hidden.add(col);
                        }
                    }
                }
                tables.put(tName, new TableSelection(e.getValue().exposed(), hidden, extra));
            }
        }
        for (String tName : liveNames) {
            if (!tables.containsKey(tName)) {
                TableInfo tInfo = findTable(live, tName);
                Set<String> hidden = new LinkedHashSet<>();
                if (tInfo != null && tInfo.columns() != null) {
                    for (var c : tInfo.columns()) {
                        if (c != null && Selection.isSensitive(c.name())) {
                            hidden.add(c.name());
                        }
                    }
                }
                tables.put(tName, new TableSelection(true, hidden, Set.of()));
            }
        }
        return new Selection(live.schemaName(), tables);
    }

    private static Map<String, Set<String>> snapshotColumns(Optional<SchemaModel> snapshot) {
        Map<String, Set<String>> out = new LinkedHashMap<>();
        if (snapshot.isEmpty()) {
            return out;
        }
        SchemaModel model = snapshot.get();
        if (model.tables() == null) {
            return out;
        }
        for (TableInfo table : model.tables()) {
            if (table == null || table.name() == null) {
                continue;
            }
            out.put(table.name(), columnNames(table));
        }
        return out;
    }

    private static Set<String> columnNames(TableInfo table) {
        Set<String> columns = new LinkedHashSet<>();
        if (table.columns() != null) {
            for (var column : table.columns()) {
                if (column != null && column.name() != null) {
                    columns.add(column.name());
                }
            }
        }
        return columns;
    }

    private static Set<String> tablesUsedByPlan(ToolPlan plan) {
        Set<String> used = new LinkedHashSet<>();
        if (plan == null || plan.tools() == null) {
            return used;
        }
        for (ToolDef tool : plan.tools()) {
            if (tool == null) {
                continue;
            }
            if (tool.table() != null) {
                used.add(tool.table());
            }
            if (tool.relatedTable() != null) {
                used.add(tool.relatedTable());
            }
        }
        return used;
    }

    private static List<String> liveTableNames(SchemaModel live) {
        List<String> names = new ArrayList<>();
        if (live.tables() != null) {
            for (TableInfo t : live.tables()) {
                if (t != null && t.name() != null) {
                    names.add(t.name());
                }
            }
        }
        return names;
    }

    private static TableInfo findTable(SchemaModel live, String name) {
        if (live.tables() == null) {
            return null;
        }
        for (TableInfo t : live.tables()) {
            if (t != null && Objects.equals(t.name(), name)) {
                return t;
            }
        }
        return null;
    }
}
