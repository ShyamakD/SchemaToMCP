package com.schematomcp.app;

import com.schematomcp.ai.AiConfig;
import com.schematomcp.ai.DescriptionEnhancer;
import com.schematomcp.ai.OpenAiCompatibleClient;
import com.schematomcp.core.CancellationToken;
import com.schematomcp.core.GenerationPipeline;
import com.schematomcp.core.GenerationResult;
import com.schematomcp.core.PipelineException;
import com.schematomcp.core.PlanFile;
import com.schematomcp.core.ProgressListener;
import com.schematomcp.db.ConnectionConfig;
import com.schematomcp.drift.DriftChecker;
import com.schematomcp.drift.SchemaSync;
import com.schematomcp.drift.SchemaWatcher;
import com.schematomcp.history.HistoryEntry;
import com.schematomcp.history.HistoryStore;
import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Arrays;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/**
 * CLI handlers for drift-related commands ({@code --check}, {@code --sync}, {@code --watch}).
 */
final class DriftCommands {

    private DriftCommands() {
    }

    /**
     * Runs the {@code --check} command, reporting drift without writing anything.
     *
     * @param values parsed option values
     * @param flags  parsed boolean flags
     * @param env    environment lookup used to resolve the password
     * @return process exit code
     */
    static int runCheck(Map<String, String> values, Set<String> flags,
                        Function<String, String> env) {
        if (trim(values.get("--interval")) != null) {
            System.err.println("--interval only applies to --watch");
            return 1;
        }
        RunContext ctx = buildContext(values, flags, env, false);
        if (ctx.exitCode != null) {
            return ctx.exitCode;
        }
        try {
            DriftChecker checker = new DriftChecker(ctx.config);
            DriftChecker.Result result = checker.check(ctx.projectDir, ctx.listener, ctx.token);
            System.out.println(result.report().format());
            if (result.report().hasDrift()) {
                return GenerationPipeline.EXIT_DRIFT;
            }
            return 0;
        } catch (PipelineException e) {
            System.err.println(e.getMessage());
            return e.exitCode();
        } finally {
            ctx.cleanup();
        }
    }

    /**
     * Runs the {@code --sync} command, regenerating the project when drift is detected.
     *
     * @param values parsed option values
     * @param flags  parsed boolean flags
     * @param env    environment lookup used to resolve the password
     * @return process exit code
     */
    static int runSync(Map<String, String> values, Set<String> flags,
                       Function<String, String> env) {
        if (trim(values.get("--interval")) != null) {
            System.err.println("--interval only applies to --watch");
            return 1;
        }
        RunContext ctx = buildContext(values, flags, env, true);
        if (ctx.exitCode != null) {
            return ctx.exitCode;
        }
        try {
            SchemaSync sync = new SchemaSync(ctx.config, ctx.enhancer);
            SchemaSync.Result result = sync.sync(ctx.projectDir, ctx.listener, ctx.token);
            System.out.println(result.report().format());
            reportSync(ctx, result);
            return 0;
        } catch (PipelineException e) {
            System.err.println(e.getMessage());
            return e.exitCode();
        } finally {
            ctx.cleanup();
        }
    }

    /**
     * Runs the {@code --watch} command, polling for drift and synchronizing on each change.
     *
     * @param values parsed option values
     * @param flags  parsed boolean flags
     * @param env    environment lookup used to resolve the password
     * @return process exit code
     */
    static int runWatch(Map<String, String> values, Set<String> flags,
                        Function<String, String> env) {
        int intervalSeconds = 60;
        String intervalRaw = trim(values.get("--interval"));
        if (intervalRaw != null) {
            try {
                intervalSeconds = Integer.parseInt(intervalRaw);
            } catch (NumberFormatException e) {
                System.err.println("--interval must be an integer >= 5");
                return 1;
            }
            if (intervalSeconds < 5) {
                System.err.println("--interval must be an integer >= 5");
                return 1;
            }
        }
        RunContext ctx = buildContext(values, flags, env, true);
        if (ctx.exitCode != null) {
            return ctx.exitCode;
        }
        System.err.println("Watching " + ctx.projectDir + " every " + intervalSeconds
                + "s (Ctrl+C to stop)");
        SchemaWatcher watcher = new SchemaWatcher(ctx.config, ctx.enhancer,
                Duration.ofSeconds(intervalSeconds));
        watcher.watch(ctx.projectDir, ctx.listener, ctx.token,
                result -> reportSync(ctx, result));
        ctx.cleanup();
        return 0;
    }

    /**
     * Prints the outcome of a sync run and records it in the project history.
     *
     * @param ctx    run context holding the plan and project directory
     * @param result sync result to report
     */
    private static void reportSync(RunContext ctx, SchemaSync.Result result) {
        if (!result.changed()) {
            System.out.println("Schema unchanged; nothing to do.");
            return;
        }
        GenerationResult gr = result.generation();
        int toolCount = (int) gr.plan().tools().stream().filter(
                t -> t != null && t.enabled()).count();
        System.out.println("Regenerated " + toolCount + " tool(s) in "
                + ctx.projectDir + " (+" + result.addedTools().size()
                + " / -" + result.removedTools().size() + " tools, "
                + result.newTables().size() + " new tables). "
                + "Rebuild and restart the server to pick up the changes.");
        try {
            HistoryStore.defaultStore().record(HistoryEntry.from(
                    gr.plan().serverName(), gr.outputDir(),
                    ctx.planFile.jdbcUrl(), ctx.planFile.schema(),
                    ctx.planFile.user(), toolCount));
        } catch (IOException | RuntimeException e) {
            System.err.println("WARN could not record project history: " + e.getMessage());
        }
    }

    private static RunContext buildContext(Map<String, String> values,
                                           Set<String> flags,
                                           Function<String, String> env,
                                           boolean useEnhancer) {
        RunContext ctx = new RunContext();
        String out = trim(values.get("--out"));
        if (trim(values.get("--plan")) != null) {
            System.err.println("--plan cannot be used with --check, --sync or --watch; "
                    + "the plan is read from <out>/.schematomcp/plan.json");
            ctx.exitCode = 1;
            return ctx;
        }
        Path projectDir;
        if (out != null) {
            projectDir = Path.of(out).toAbsolutePath().normalize();
        } else {
            System.err.println("Missing required option --out");
            ctx.exitCode = 1;
            return ctx;
        }
        Path planPath = projectDir.resolve(".schematomcp").resolve("plan.json");
        try {
            ctx.planFile = PlanFile.load(planPath);
        } catch (IOException e) {
            System.err.println("No plan.json in " + projectDir + "; is this a generated project?");
            ctx.exitCode = 1;
            return ctx;
        }
        ctx.projectDir = projectDir;
        String url = trim(values.get("--url"));
        if (url == null) {
            url = ctx.planFile.jdbcUrl();
        }
        if (url == null || url.isBlank()) {
            System.err.println("Missing required option --url (not present in plan)");
            ctx.exitCode = 1;
            return ctx;
        }
        String user = trim(values.get("--user"));
        if (user == null) {
            user = ctx.planFile.user();
        }
        if (user == null || user.isBlank()) {
            System.err.println("Missing required option --user (not present in plan)");
            ctx.exitCode = 1;
            return ctx;
        }
        String schema = trim(values.get("--schema"));
        if (schema == null) {
            schema = ctx.planFile.schema();
        }
        if (schema == null || schema.isBlank()) {
            schema = "public";
        }
        String passwordVariable = trim(values.get("--password-env"));
        if (passwordVariable == null) {
            System.err.println("Missing required option --password-env");
            ctx.exitCode = 1;
            return ctx;
        }
        String password = env == null ? null : env.apply(passwordVariable);
        if (password == null || password.isEmpty()) {
            System.err.println("Environment variable " + passwordVariable
                    + " is not set or empty");
            ctx.exitCode = 1;
            return ctx;
        }
        char[] passwordChars = password.toCharArray();
        try {
            ctx.config = ConnectionConfig.fromJdbcUrl(url, user, passwordChars, schema);
        } finally {
            Arrays.fill(passwordChars, '\0');
        }
        if (useEnhancer && flags.contains("--ai")) {
            AiConfig aiConfig = AiConfig.fromEnv().orElse(null);
            if (aiConfig != null) {
                ctx.enhancer = new DescriptionEnhancer(new OpenAiCompatibleClient(aiConfig), 4);
            } else {
                System.err.println("AI not configured; continuing without enhancement.");
            }
        }
        ctx.listener = new TextProgressListener(System.err);
        ctx.token = new CancellationToken();
        ctx.shutdownHook = new Thread(ctx.token::cancel, "schematomcp-cli-cancel");
        Runtime.getRuntime().addShutdownHook(ctx.shutdownHook);
        ctx.exitCode = null;
        return ctx;
    }

    private static String trim(String s) {
        if (s == null) {
            return null;
        }
        String t = s.trim();
        return t.isEmpty() ? null : t;
    }

    private static final class RunContext {
        Integer exitCode;
        PlanFile planFile;
        Path projectDir;
        ConnectionConfig config;
        DescriptionEnhancer enhancer;
        ProgressListener listener;
        CancellationToken token;
        Thread shutdownHook;

        void cleanup() {
            if (shutdownHook != null) {
                try {
                    Runtime.getRuntime().removeShutdownHook(shutdownHook);
                } catch (IllegalStateException ignored) {
                    // JVM shutting down.
                }
            }
        }
    }
}
