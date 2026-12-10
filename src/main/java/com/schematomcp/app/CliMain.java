package com.schematomcp.app;

import com.schematomcp.ai.AiConfig;
import com.schematomcp.ai.DescriptionEnhancer;
import com.schematomcp.ai.OpenAiCompatibleClient;
import com.schematomcp.core.CancellationToken;
import com.schematomcp.core.GenerationPipeline;
import com.schematomcp.core.GenerationRequest;
import com.schematomcp.core.GenerationResult;
import com.schematomcp.core.OutputOptions;
import com.schematomcp.core.PipelineException;
import com.schematomcp.core.PlanFile;
import com.schematomcp.core.ProgressListener;
import com.schematomcp.db.ConnectionConfig;
import com.schematomcp.db.SchemaIntrospector;
import com.schematomcp.db.SimpleConnectionPool;
import com.schematomcp.history.HistoryEntry;
import com.schematomcp.history.HistoryStore;
import com.schematomcp.model.ParamDef;
import com.schematomcp.model.SchemaModel;
import com.schematomcp.model.ToolDef;
import com.schematomcp.model.ToolPlan;
import com.schematomcp.plan.PlannerOptions;
import com.schematomcp.plan.Selection;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/**
 * Headless command-line entry point for SchemaToMCP.
 *
 * <p>The parser accepts the flags from section 12 of the specification, builds a
 * {@link GenerationRequest} and runs the {@link GenerationPipeline}. Progress is written to
 * standard error while the generated summary or the dry-run tool listing is written to standard
 * output. A shutdown hook cancels the running pipeline when the JVM is interrupted.</p>
 */
public final class CliMain {

    private static final String USAGE = """
            Usage: schema-to-mcp [--cli] [options]
                   schema-to-mcp                  Launch the GUI

            Options:
              --cli                     Run headless (no GUI)
              --url <jdbc-url>          PostgreSQL JDBC URL
              --user <name>             Database user
              --password-env <VAR>      Environment variable holding the password (never a password flag)
              --schema <name>           Schema to introspect (default: public)
              --tables <t1,t2>          Comma-separated tables to expose
              --hide <table.col,...>    Columns to hide
              --filter <table.col,...>  Extra columns to expose as filters
              --plan <file>             Load/save plan file
              --out <dir>               Output directory (required for generation)
              --package <java.pkg>      Java package (default: <db>mcp)
              --server-name <name>      Server name (default: <db>-mcp)
              --overwrite               Overwrite existing output (backs it up first)
              --ai                      Improve tool descriptions with AI (needs AI_BASE_URL, AI_API_KEY, AI_MODEL)
              --dry-run                 INTROSPECT, PLAN, VALIDATE and print tools; write nothing
              --check                   Check schema drift (no writes); exits 0 no drift, 6 drift
              --sync                    Regenerate project from current schema, restoring edits
              --watch                   Watch for schema changes and regenerate on drift
              --interval <seconds>      Poll interval for --watch (default 60, min 5)
              --list-history            List remembered projects (newest first) and exit
              --help                    Show this help and exit

            Exit codes: 0 ok, 1 user error, 2 DB connection error, 3 validation failure,
                        4 compile failure, 5 I/O failure, 6 schema drift (--check), 130 cancelled.
            """;

    private static final Set<String> VALUE_FLAGS = Set.of(
            "--url", "--user", "--password-env", "--schema", "--tables", "--hide", "--filter",
            "--plan", "--out", "--package", "--server-name", "--interval");

    private static final Set<String> BOOLEAN_FLAGS = Set.of(
            "--cli", "--overwrite", "--ai", "--dry-run", "--check", "--sync", "--watch",
            "--list-history", "--help");

    private CliMain() {
    }

    /**
     * Runs the command-line interface using the process environment.
     *
     * @param args raw command-line arguments
     * @return the process exit code
     */
    public static int run(String[] args) {
        return run(args, System::getenv);
    }

    /**
     * Runs the command-line interface with an injectable environment lookup.
     *
     * @param args raw command-line arguments
     * @param env  lookup used to resolve the password environment variable
     * @return {@code 0} on success, {@code 1} for user errors, the pipeline exit code otherwise
     */
    public static int run(String[] args, Function<String, String> env) {
        String[] effective = args == null ? new String[0] : args;
        if (effective.length == 0) {
            printUsage(System.out);
            return 0;
        }
        Map<String, String> values = new HashMap<>();
        Set<String> flags = new HashSet<>();
        int parseStatus = parseArguments(effective, values, flags);
        if (parseStatus >= 0) {
            return parseStatus;
        }
        if (flags.contains("--help")) {
            printUsage(System.out);
            return 0;
        }
        if (flags.contains("--list-history")) {
            listHistory();
            return 0;
        }
        boolean checkMode = flags.contains("--check");
        boolean syncMode = flags.contains("--sync");
        boolean watchMode = flags.contains("--watch");
        int modeCount = (checkMode ? 1 : 0) + (syncMode ? 1 : 0) + (watchMode ? 1 : 0);
        if (modeCount > 1) {
            return usageError("Use only one of --check, --sync, --watch");
        }
        if (modeCount > 0 && flags.contains("--dry-run")) {
            return usageError("--dry-run cannot be combined with --check, --sync, --watch");
        }
        if (checkMode) {
            return DriftCommands.runCheck(values, flags, env);
        }
        if (syncMode) {
            return DriftCommands.runSync(values, flags, env);
        }
        if (watchMode) {
            return DriftCommands.runWatch(values, flags, env);
        }
        DescriptionEnhancer enhancer = null;
        if (flags.contains("--ai")) {
            AiConfig aiConfig = AiConfig.fromEnv().orElse(null);
            if (aiConfig == null) {
                System.err.println("AI is not configured (set AI_BASE_URL, AI_API_KEY and AI_MODEL); "
                        + "continuing without it.");
            } else {
                enhancer = new DescriptionEnhancer(new OpenAiCompatibleClient(aiConfig), 4);
            }
        }
        String url = trimToNull(values.get("--url"));
        if (url == null) {
            return usageError("Missing required option --url");
        }
        String user = trimToNull(values.get("--user"));
        if (user == null) {
            return usageError("Missing required option --user");
        }
        String passwordVariable = trimToNull(values.get("--password-env"));
        if (passwordVariable == null) {
            return usageError("Missing required option --password-env");
        }
        String password = env == null ? null : env.apply(passwordVariable);
        if (password == null || password.isEmpty()) {
            return usageError("Environment variable " + passwordVariable
                    + " is not set or empty (never pass a password flag)");
        }
        boolean dryRun = flags.contains("--dry-run");
        String planPath = trimToNull(values.get("--plan"));
        PlanFile planFile = loadPlan(planPath);
        if (planFile == null && planPath != null) {
            return 1;
        }
        String out = trimToNull(values.get("--out"));
        if (out == null && planFile != null && planFile.output() != null) {
            out = trimToNull(planFile.output().outputDir());
        }
        if (!dryRun && out == null) {
            return usageError("Missing required option --out");
        }
        String schema = trimToNull(values.get("--schema"));
        if (schema == null && planFile != null) {
            schema = trimToNull(planFile.schema());
        }
        if (schema == null) {
            schema = "public";
        }
        String database = databaseName(url);
        String serverName = trimToNull(values.get("--server-name"));
        String javaPackage = trimToNull(values.get("--package"));
        String groupId = null;
        boolean overwrite = flags.contains("--overwrite");
        if (planFile != null && planFile.output() != null) {
            OutputOptions planOutput = planFile.output();
            serverName = serverName != null ? serverName : trimToNull(planOutput.serverName());
            javaPackage = javaPackage != null ? javaPackage : trimToNull(planOutput.javaPackage());
            groupId = trimToNull(planOutput.groupId());
            overwrite = overwrite || planOutput.overwrite();
        }
        if (serverName == null) {
            serverName = database + "-mcp";
        }
        if (javaPackage == null) {
            javaPackage = database.replaceAll("[^A-Za-z0-9]", "").toLowerCase(Locale.ROOT) + "mcp";
            if (Character.isDigit(javaPackage.charAt(0))) {
                javaPackage = "db" + javaPackage;
            }
        }
        if (groupId == null) {
            groupId = "com.example";
        }
        OutputOptions output = new OutputOptions(out, serverName, javaPackage, groupId, overwrite);
        PlannerOptions plannerOptions = new PlannerOptions(serverName, javaPackage);
        Set<String> tables = parseCsv(values.get("--tables"));
        Set<String> hide = parseCsv(values.get("--hide"));
        Set<String> filter = parseCsv(values.get("--filter"));
        char[] passwordChars = password.toCharArray();
        ConnectionConfig config;
        try {
            config = ConnectionConfig.fromJdbcUrl(url, user, passwordChars, schema);
        } finally {
            Arrays.fill(passwordChars, '\0');
        }
        Selection selection = null;
        if (!tables.isEmpty() || !hide.isEmpty() || !filter.isEmpty()) {
            try {
                selection = buildSelection(config, tables, hide, filter);
            } catch (Exception e) {
                System.err.println("Failed to read schema for selection: " + message(e));
                return 2;
            }
        } else if (planFile != null) {
            selection = planFile.selection();
        }
        GenerationRequest request = new GenerationRequest(config, schema, selection,
                plannerOptions, output, dryRun);
        CancellationToken token = new CancellationToken();
        TextProgressListener listener = new TextProgressListener(System.err);
        Thread shutdownHook = new Thread(token::cancel, "schematomcp-cli-cancel");
        Runtime runtime = Runtime.getRuntime();
        runtime.addShutdownHook(shutdownHook);
        try {
            GenerationPipeline pipeline = enhancer == null
                    ? new GenerationPipeline() : GenerationPipeline.withEnhancer(enhancer);
            GenerationResult result = pipeline.run(request, listener, token);
            for (String warning : result.warnings()) {
                System.err.println("WARN " + warning);
            }
            if (dryRun) {
                printDryRun(result.plan());
                return 0;
            }
            long toolCount = result.plan().tools().stream().filter(ToolDef::enabled).count();
            try {
                HistoryStore.defaultStore().record(HistoryEntry.from(result.plan().serverName(),
                        result.outputDir(), config.jdbcUrl(), schema, config.user(), (int) toolCount));
            } catch (IOException | RuntimeException e) {
                System.err.println("WARN could not record project history: " + message(e));
            }
            System.out.println("Generated " + toolCount + " tool(s), " + result.fileCount()
                    + " file(s) in " + result.outputDir());
            return 0;
        } catch (PipelineException e) {
            System.err.println(e.getMessage());
            return e.exitCode();
        } finally {
            removeShutdownHook(runtime, shutdownHook);
        }
    }

    private static int parseArguments(String[] args, Map<String, String> values, Set<String> flags) {
        for (int i = 0; i < args.length; i++) {
            String arg = args[i];
            if (arg == null || !arg.startsWith("--")) {
                System.err.println("Unexpected argument: " + arg);
                printUsage(System.err);
                return 1;
            }
            if (VALUE_FLAGS.contains(arg)) {
                if (i + 1 >= args.length) {
                    System.err.println("Missing value for option " + arg);
                    printUsage(System.err);
                    return 1;
                }
                values.put(arg, args[++i]);
            } else if (BOOLEAN_FLAGS.contains(arg)) {
                flags.add(arg);
            } else {
                System.err.println("Unknown option: " + arg);
                printUsage(System.err);
                return 1;
            }
        }
        return -1;
    }

    private static PlanFile loadPlan(String path) {
        if (path == null) {
            return null;
        }
        try {
            return PlanFile.load(Path.of(path));
        } catch (IOException | RuntimeException e) {
            System.err.println("Failed to load plan file '" + path + "': " + message(e));
            return null;
        }
    }

    private static Selection buildSelection(ConnectionConfig config, Set<String> tables,
                                            Set<String> hide, Set<String> filter)
            throws Exception {
        SimpleConnectionPool pool = new SimpleConnectionPool(config::open);
        try {
            int threads = Math.max(1,
                    Math.min(8, Runtime.getRuntime().availableProcessors() * 2));
            SchemaModel model = new SchemaIntrospector(pool, threads)
                    .introspect(config.schema(), ProgressListener.NOOP, new CancellationToken());
            return CliSelections.apply(model, tables, hide, filter);
        } finally {
            pool.shutdown();
        }
    }

    private static void listHistory() {
        List<HistoryEntry> entries = HistoryStore.defaultStore().load();
        if (entries.isEmpty()) {
            System.out.println("No projects yet.");
            return;
        }
        for (HistoryEntry entry : entries) {
            System.out.println(entry.generatedAt() + "  " + entry.name() + "  " + entry.outputDir()
                    + "  (" + entry.toolCount() + " tools)");
        }
    }

    private static void printDryRun(ToolPlan plan) {
        for (ToolDef tool : plan.tools()) {
            if (!tool.enabled()) {
                continue;
            }
            StringBuilder line = new StringBuilder(tool.name()).append('(');
            for (int i = 0; i < tool.params().size(); i++) {
                if (i > 0) {
                    line.append(", ");
                }
                ParamDef param = tool.params().get(i);
                line.append(param.name());
            }
            line.append(')');
            System.out.println(line);
        }
    }

    private static Set<String> parseCsv(String value) {
        Set<String> result = new LinkedHashSet<>();
        if (value == null) {
            return result;
        }
        for (String token : value.split(",")) {
            String trimmed = token.trim();
            if (!trimmed.isEmpty()) {
                result.add(trimmed);
            }
        }
        return result;
    }

    private static String databaseName(String url) {
        String value = url;
        int query = value.indexOf('?');
        if (query >= 0) {
            value = value.substring(0, query);
        }
        int slash = value.lastIndexOf('/');
        String database;
        if (slash >= 0) {
            database = value.substring(slash + 1);
        } else {
            int colon = value.lastIndexOf(':');
            database = colon >= 0 ? value.substring(colon + 1) : value;
        }
        database = database.trim();
        return database.isEmpty() ? "db" : database;
    }

    private static int usageError(String message) {
        System.err.println(message);
        printUsage(System.err);
        return 1;
    }

    private static void removeShutdownHook(Runtime runtime, Thread hook) {
        try {
            runtime.removeShutdownHook(hook);
        } catch (IllegalStateException ignored) {
            // The JVM is already shutting down; the hook will run and cancel the token.
        }
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static String message(Throwable throwable) {
        if (throwable == null) {
            return "unknown error";
        }
        String text = throwable.getMessage();
        return text == null || text.isBlank() ? throwable.getClass().getSimpleName() : text;
    }

    private static void printUsage(PrintStream out) {
        out.println(USAGE);
    }
}
