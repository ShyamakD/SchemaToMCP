package com.schematomcp.codegen;

import com.schematomcp.core.CancellationToken;
import com.schematomcp.core.OutputOptions;
import com.schematomcp.core.PlanFile;
import com.schematomcp.core.ProgressListener;
import com.schematomcp.core.SchemaSnapshot;
import com.schematomcp.core.Stage;
import com.schematomcp.core.StageResult;
import com.schematomcp.io.Manifest;
import com.schematomcp.model.SchemaModel;
import com.schematomcp.model.ToolDef;
import com.schematomcp.model.ToolPlan;
import com.schematomcp.plan.Selection;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.Callable;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;

/**
 * Renders the generated Maven project into a staging directory.
 *
 * <p>Files are rendered from classpath templates and written in parallel, one task per file,
 * while a {@link Manifest} records their sizes and SHA-256 hashes. After the project files the
 * generator writes {@code .schematomcp/plan.json} and finally the manifest itself. Failures are
 * reported as {@link IOException}s naming the file; this class never deletes the staging
 * directory, leaving cleanup to the caller.</p>
 */
public final class CodeGenerator {

    static final String VAR_GROUP_ID = "groupId";
    static final String VAR_ARTIFACT_ID = "artifactId";
    static final String VAR_JAVA_PACKAGE = "javaPackage";
    static final String VAR_MAIN_CLASS = "mainClass";
    static final String VAR_SERVER_NAME = "serverName";
    static final String VAR_TOOL_COUNT = "toolCount";
    static final String VAR_TOOLS_TABLE = "toolsTable";
    static final String VAR_GENERATED_DATE = "generatedDate";
    static final String VAR_SERVER_NAME_LITERAL = "serverNameLiteral";
    static final String VAR_INSTRUCTIONS_LITERAL = "instructionsLiteral";

    private static final String POM_TEMPLATE = "pom.xml.tmpl";
    private static final String README_TEMPLATE = "README.md.tmpl";
    private static final String ENV_TEMPLATE = "env.example.tmpl";
    private static final String GITIGNORE_TEMPLATE = "gitignore.tmpl";
    private static final String SERVER_TEMPLATE = "McpServer.java.tmpl";
    private static final Path POM_PATH = Path.of("pom.xml");
    private static final Path README_PATH = Path.of("README.md");
    private static final Path ENV_PATH = Path.of(".env.example");
    private static final Path GITIGNORE_PATH = Path.of(".gitignore");
    private static final Path PLAN_PATH = Path.of(".schematomcp", "plan.json");

    private final ExecutorService executor;
    /**
     * Creates a generator that uses the supplied executor for parallel file rendering.
     *
     * @param executor executor used to render and write files concurrently
     * @throws NullPointerException if {@code executor} is {@code null}
     */
    public CodeGenerator(ExecutorService executor) {
        this.executor = Objects.requireNonNull(executor, "executor");
    }

    /**
     * Renders the generated project and writes it into a staging directory.
     *
     * <p>Every rendered file is written through {@link Manifest#writeAndRecord(Path, Path,
     * String)} on a separate executor task. The plan file is then persisted with
     * {@link PlanFile#save(Path, PlanFile)} and finally the manifest is written. The token is
     * checked before any file is scheduled and again inside each task.</p>
     *
     * @param plan       tool plan to embed in the generated project
     * @param model      introspected schema used for the plan file
     * @param options    output and naming options
     * @param stagingDir staging directory that receives the generated project
     * @param listener   progress listener
     * @param token      cooperative cancellation token
     * @return the relative paths of the rendered project files, excluding the plan file
     * @throws IOException           if a file cannot be rendered or written
     * @throws CancellationException if the token is already cancelled or becomes cancelled
     */
    public List<Path> render(ToolPlan plan, SchemaModel model, OutputOptions options,
                             Path stagingDir, ProgressListener listener, CancellationToken token)
            throws IOException {
        return render(plan, model, options, null, null, null, stagingDir, listener, token);
    }

    /**
     * Renders the generated project and writes it into a staging directory, recording the
     * selection and connection details in the saved plan file.
     *
     * <p>The {@code selection}, {@code jdbcUrl} and {@code user} values are written into
     * {@code .schematomcp/plan.json}; a {@code null} value is stored as empty values.</p>
     *
     * @param plan       tool plan to embed in the generated project
     * @param model      introspected schema used for the plan file
     * @param options    output and naming options
     * @param selection  selection to record in the plan file, or {@code null} for empty values
     * @param jdbcUrl    JDBC URL to record in the plan file, or {@code null} for an empty value
     * @param user       database user to record in the plan file, or {@code null} for an empty value
     * @param stagingDir staging directory that receives the generated project
     * @param listener   progress listener
     * @param token      cooperative cancellation token
     * @return the relative paths of the rendered project files, excluding the plan file
     * @throws IOException           if a file cannot be rendered or written
     * @throws CancellationException if the token is already cancelled or becomes cancelled
     */
    public List<Path> render(ToolPlan plan, SchemaModel model, OutputOptions options,
                             Selection selection, String jdbcUrl, String user,
                             Path stagingDir, ProgressListener listener, CancellationToken token)
            throws IOException {
        Objects.requireNonNull(plan, "plan");
        Objects.requireNonNull(model, "model");
        Objects.requireNonNull(options, "options");
        Objects.requireNonNull(stagingDir, "stagingDir");
        Objects.requireNonNull(listener, "listener");
        Objects.requireNonNull(token, "token");
        token.throwIfCancelled();

        List<RenderedFile> files;
        try {
            files = planFiles(plan, model, options);
        } catch (UncheckedIOException e) {
            throw new IOException("Failed to load a render template: " + e.getMessage(),
                    e.getCause());
        }
        listener.stageStarted(Stage.RENDER, files.size());
        Manifest manifest = new Manifest();
        List<Callable<Void>> tasks = new ArrayList<>(files.size());
        for (RenderedFile file : files) {
            token.throwIfCancelled();
            tasks.add(() -> {
                token.throwIfCancelled();
                manifest.writeAndRecord(stagingDir, file.relativePath(), file.content());
                listener.unitCompleted(Stage.RENDER, file.relativePath().toString());
                return null;
            });
        }

        List<Future<Void>> results;
        try {
            results = executor.invokeAll(tasks);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            listener.stageFinished(Stage.RENDER, StageResult.CANCELLED);
            throw new CancellationException("Interrupted while rendering files");
        }

        for (int i = 0; i < results.size(); i++) {
            try {
                results.get(i).get();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                listener.stageFinished(Stage.RENDER, StageResult.CANCELLED);
                throw new CancellationException("Interrupted while rendering files");
            } catch (ExecutionException e) {
                Throwable cause = e.getCause();
                if (cause instanceof CancellationException || token.isCancelled()) {
                    listener.stageFinished(Stage.RENDER, StageResult.CANCELLED);
                    throw new CancellationException("Rendering cancelled");
                }
                listener.stageFinished(Stage.RENDER, StageResult.FAILED);
                throw new IOException("Failed to render file '" + files.get(i).relativePath()
                        + "': " + message(cause), cause);
            }
        }

        try {
            token.throwIfCancelled();
            PlanFile.save(stagingDir.resolve(PLAN_PATH), buildPlanFile(plan, model, options,
                    selection, jdbcUrl, user));
            manifest.recordExisting(stagingDir, PLAN_PATH);
        } catch (CancellationException e) {
            listener.stageFinished(Stage.RENDER, StageResult.CANCELLED);
            throw e;
        } catch (IOException e) {
            listener.stageFinished(Stage.RENDER, StageResult.FAILED);
            throw new IOException("Failed to write '" + PLAN_PATH + "': " + e.getMessage(), e);
        }
        try {
            token.throwIfCancelled();
            Selection snapshotSelection = selection == null ? Selection.defaults(model) : selection;
            SchemaSnapshot.save(stagingDir.resolve(SchemaSnapshot.PATH), model, snapshotSelection);
            manifest.recordExisting(stagingDir, SchemaSnapshot.PATH);
        } catch (CancellationException e) {
            listener.stageFinished(Stage.RENDER, StageResult.CANCELLED);
            throw e;
        } catch (IOException e) {
            listener.stageFinished(Stage.RENDER, StageResult.FAILED);
            throw new IOException("Failed to write '" + SchemaSnapshot.PATH + "': "
                    + e.getMessage(), e);
        }

        try {
            token.throwIfCancelled();
            manifest.write(stagingDir);
        } catch (CancellationException e) {
            listener.stageFinished(Stage.RENDER, StageResult.CANCELLED);
            throw e;
        } catch (IOException e) {
            listener.stageFinished(Stage.RENDER, StageResult.FAILED);
            throw new IOException("Failed to write '.schematomcp/manifest.json': "
                    + e.getMessage(), e);
        }

        listener.stageFinished(Stage.RENDER, StageResult.SUCCESS);
        return files.stream().map(RenderedFile::relativePath).toList();
    }

    /**
     * Builds the rendered files for a plan.
     *
     * <p>This package-visible method is the extension point a later milestone uses to add the
     * protocol, transport, database and tool classes.</p>
     *
     * @param plan    tool plan
     * @param model   introspected schema
     * @param options output and naming options
     * @return rendered files in a stable order
     */
    List<RenderedFile> planFiles(ToolPlan plan, SchemaModel model, OutputOptions options) {
        List<RenderedFile> files = new ArrayList<>();
        files.add(new RenderedFile(POM_PATH,
                Template.render(load(POM_TEMPLATE), pomModel(options))));
        files.add(new RenderedFile(README_PATH,
                Template.render(load(README_TEMPLATE), readmeModel(plan, options))));
        files.add(new RenderedFile(ENV_PATH,
                Template.render(load(ENV_TEMPLATE), Map.of())));
        files.add(new RenderedFile(GITIGNORE_PATH,
                Template.render(load(GITIGNORE_TEMPLATE), Map.of())));
        files.add(new RenderedFile(serverPath(options.javaPackage()),
                Template.render(load(SERVER_TEMPLATE), serverModel(plan, options))));
        files.add(new RenderedFile(javaPath(options.javaPackage(), "protocol", "JsonRpc.java"),
                Template.render(load("JsonRpc.java.tmpl"), packageModel(options))));
        files.add(new RenderedFile(javaPath(options.javaPackage(), "protocol", "McpDispatcher.java"),
                Template.render(load("McpDispatcher.java.tmpl"), dispatcherModel(plan, options))));
        files.add(new RenderedFile(javaPath(options.javaPackage(), "transport", "ServerLimits.java"),
                Template.render(load("ServerLimits.java.tmpl"), packageModel(options))));
        files.add(new RenderedFile(javaPath(options.javaPackage(), "transport", "StdioTransport.java"),
                Template.render(load("StdioTransport.java.tmpl"), packageModel(options))));
        files.add(new RenderedFile(javaPath(options.javaPackage(), "transport", "HttpTransport.java"),
                Template.render(load("HttpTransport.java.tmpl"), packageModel(options))));
        files.add(new RenderedFile(javaPath(options.javaPackage(), "db", "Database.java"),
                Template.render(load("Database.java.tmpl"), packageModel(options))));
        files.add(new RenderedFile(javaPath(options.javaPackage(), "core", "Tool.java"),
                Template.render(load("Tool.java.tmpl"), packageModel(options))));
        files.add(new RenderedFile(javaPath(options.javaPackage(), "core", "ToolSupport.java"),
                Template.render(load("ToolSupport.java.tmpl"), packageModel(options))));
        files.add(new RenderedFile(javaPath(options.javaPackage(), "tools", "ToolRegistry.java"),
                Template.render(load("ToolRegistry.java.tmpl"), ToolSourceRenderer.registryModel(plan, options))));
        files.addAll(ToolSourceRenderer.render(plan, model, options));
        return files;
    }

    private static PlanFile buildPlanFile(ToolPlan plan, SchemaModel model, OutputOptions options) {
        return buildPlanFile(plan, model, options, null, null, null);
    }

    private static PlanFile buildPlanFile(ToolPlan plan, SchemaModel model, OutputOptions options,
                                          Selection selection, String jdbcUrl, String user) {
        Selection sel = selection == null
                ? new Selection(model.schemaName(), Map.of()) : selection;
        String url = jdbcUrl == null ? "" : jdbcUrl;
        String usr = user == null ? "" : user;
        return new PlanFile("1.0", url, usr, model.schemaName(), sel, plan, options);
    }

    private static Map<String, Object> pomModel(OutputOptions options) {
        String javaPackage = options.javaPackage();
        return Map.of(
                VAR_GROUP_ID, options.groupId(),
                VAR_ARTIFACT_ID, options.serverName(),
                VAR_JAVA_PACKAGE, javaPackage,
                VAR_MAIN_CLASS, javaPackage + ".McpServer");
    }

    private static Map<String, Object> readmeModel(ToolPlan plan, OutputOptions options) {
        return Map.of(
                VAR_SERVER_NAME, plan.serverName(),
                VAR_TOOL_COUNT, Integer.toString(enabledToolCount(plan)),
                VAR_TOOLS_TABLE, toolsTable(plan),
                VAR_ARTIFACT_ID, options.serverName(),
                VAR_JAVA_PACKAGE, options.javaPackage(),
                VAR_GENERATED_DATE, LocalDate.now().toString());
    }

    private static Map<String, Object> serverModel(ToolPlan plan, OutputOptions options) {
        return Map.of(
                VAR_JAVA_PACKAGE, options.javaPackage(),
                VAR_SERVER_NAME_LITERAL, JavaNames.javaStringLiteral(plan.serverName()),
                VAR_TOOL_COUNT, Integer.toString(enabledToolCount(plan)));
    }

    private static Map<String, Object> packageModel(OutputOptions options) {
        return Map.of(VAR_JAVA_PACKAGE, options.javaPackage());
    }

    private static Map<String, Object> dispatcherModel(ToolPlan plan, OutputOptions options) {
        return Map.of(
                VAR_JAVA_PACKAGE, options.javaPackage(),
                VAR_SERVER_NAME_LITERAL, JavaNames.javaStringLiteral(plan.serverName()),
                VAR_INSTRUCTIONS_LITERAL, JavaNames.javaStringLiteral(ToolSourceRenderer.instructions(plan)));
    }

    private static int enabledToolCount(ToolPlan plan) {
        return (int) plan.tools().stream().filter(ToolDef::enabled).count();
    }

    private static String toolsTable(ToolPlan plan) {
        StringBuilder table = new StringBuilder();
        for (ToolDef tool : plan.tools()) {
            if (!tool.enabled()) {
                continue;
            }
            if (!table.isEmpty()) {
                table.append('\n');
            }
            table.append("| `").append(tool.name()).append("` | ")
                    .append(tool.kind()).append(" | ")
                    .append(escapeCell(tool.description())).append(" |");
        }
        return table.toString();
    }

    private static String escapeCell(String text) {
        if (text == null) {
            return "";
        }
        return text.replace("|", "\\|").replace("\r", " ").replace("\n", " ");
    }

    private static Path serverPath(String javaPackage) {
        return javaPath(javaPackage, "", "McpServer.java");
    }

    private static Path javaPath(String javaPackage, String subPackage, String fileName) {
        List<String> parts = new ArrayList<>();
        parts.add("src");
        parts.add("main");
        parts.add("java");
        if (javaPackage != null && !javaPackage.isBlank()) {
            for (String part : javaPackage.split("\\.")) {
                if (!part.isEmpty()) {
                    parts.add(part);
                }
            }
        }
        if (subPackage != null && !subPackage.isBlank()) {
            for (String part : subPackage.split("\\.")) {
                if (!part.isEmpty()) {
                    parts.add(part);
                }
            }
        }
        parts.add(fileName);
        return Path.of(parts.get(0), parts.subList(1, parts.size()).toArray(String[]::new));
    }

    private static String load(String templateName) {
        String resource = "/templates/" + templateName;
        try (InputStream stream = CodeGenerator.class.getResourceAsStream(resource)) {
            if (stream == null) {
                throw new UncheckedIOException(new IOException("Missing template " + resource));
            }
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException("Failed to read template " + resource, e);
        }
    }

    private static String message(Throwable throwable) {
        if (throwable == null) {
            return "unknown error";
        }
        String message = throwable.getMessage();
        return message == null || message.isBlank()
                ? throwable.getClass().getSimpleName() : message;
    }
}
