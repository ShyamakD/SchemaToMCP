package com.schematomcp.generated;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.schematomcp.codegen.CodeGenerator;
import com.schematomcp.core.*;
import com.schematomcp.db.*;
import com.schematomcp.model.*;
import com.schematomcp.plan.*;
import com.schematomcp.validate.CompileChecker;
import java.io.*;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Assumptions;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.utility.MountableFile;

/** Boots the shop database, generates the MCP server and runs it over HTTP or stdio. */
public final class GeneratedServerHarness implements AutoCloseable {
    private static final String SERVER_NAME = "shop-mcp", JAVA_PACKAGE = "com.example.shopmcp";
    private static final int THREADS = 4;
    private static final Duration HEALTH_TIMEOUT = Duration.ofSeconds(15);
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private final Path root;
    private final ToolPlan plan;
    private final String dbUrl, dbUser, dbPassword;
    private final PostgreSQLContainer<?> container;
    private final List<Process> processes = new ArrayList<>();

    private GeneratedServerHarness(Path root, ToolPlan plan, String dbUrl, String dbUser,
            String dbPassword, PostgreSQLContainer<?> container) {
        this.root = root; this.plan = plan; this.dbUrl = dbUrl;
        this.dbUser = dbUser; this.dbPassword = dbPassword; this.container = container;
    }

    /** Boots the database, generates the server into {@code tempDir/out} and compiles it. */
    public static GeneratedServerHarness create(Path tempDir) throws Exception {
        PostgreSQLContainer<?> container = null;
        String url, user, password;
        if (dockerAvailable()) {
            container = new PostgreSQLContainer<>("postgres:16").withDatabaseName("shop")
                    .withUsername("shop").withPassword("shop")
                    .withCopyFileToContainer(
                            MountableFile.forHostPath(Path.of("sample-db/shop.sql")),
                            "/docker-entrypoint-initdb.d/shop.sql");
            container.start();
            url = container.getJdbcUrl(); user = container.getUsername();
            password = container.getPassword();
        } else {
            url = System.getenv("TEST_DB_URL");
            Assumptions.assumeTrue(url != null && !url.isBlank(),
                    "Docker is unavailable and TEST_DB_URL is not set");
            user = Objects.requireNonNullElse(System.getenv("TEST_DB_USER"), "");
            password = Objects.requireNonNullElse(System.getenv("TEST_DB_PASSWORD"), "");
        }
        try {
            ConnectionConfig config =
                    ConnectionConfig.fromJdbcUrl(url, user, password.toCharArray(), "public");
            SimpleConnectionPool pool = new SimpleConnectionPool(config::open, THREADS);
            SchemaModel model;
            try {
                model = new SchemaIntrospector(pool, THREADS).introspect(
                        "public", ProgressListener.NOOP, new CancellationToken());
            } finally { pool.shutdown(); }
            ToolPlan plan = ToolPlanner.plan(
                    model, Selection.defaults(model), new PlannerOptions(SERVER_NAME, JAVA_PACKAGE));
            Path root = tempDir.resolve("out");
            ExecutorService executor = Executors.newFixedThreadPool(THREADS);
            try {
                new CodeGenerator(executor).render(plan, model, new OutputOptions(
                        root.toString(), SERVER_NAME, JAVA_PACKAGE, "com.example", true),
                        root, ProgressListener.NOOP, new CancellationToken());
            } finally { executor.shutdown(); }
            CompileReport report = new CompileChecker().check(root, ProgressListener.NOOP);
            if (!report.ok()) throw new IllegalStateException(
                    "Generated server failed to compile:\n" + String.join("\n", report.diagnostics()));
            return new GeneratedServerHarness(root, plan, url, user, password, container);
        } catch (Exception | Error failure) {
            if (container != null) try { container.stop(); } catch (RuntimeException ignored) { }
            throw failure;
        }
    }

    /** Java package of the generated server. */
    public String pkg() { return plan.javaPackage(); }

    /** Root of the generated Maven project. */
    public Path root() { return root; }

    /** Tool plan used to generate the server. */
    public ToolPlan plan() { return plan; }

    /** Starts HTTP mode on a free port, waiting up to 15 s for a 200 from {@code /health}. */
    public RunningHttp startHttp() throws Exception { return startHttp(Map.of()); }

    /**
     * Starts HTTP mode on a free port with extra environment variables for the child process,
     * waiting up to 15 s for a 200 from {@code /health}.
     */
    public RunningHttp startHttp(Map<String, String> extraEnvironment) throws Exception {
        int port;
        try (ServerSocket socket = new ServerSocket(0)) { port = socket.getLocalPort(); }
        Process process = launch(true, port, extraEnvironment);
        RunningHttp running = new RunningHttp(process, port);
        long deadline = System.nanoTime() + HEALTH_TIMEOUT.toNanos();
        while (System.nanoTime() < deadline) {
            if (!process.isAlive()) break;
            try { if (running.get("/health", Map.of()).status() == 200) return running; }
            catch (RuntimeException ignored) { }
            Thread.sleep(200L);
        }
        running.close();
        throw new IllegalStateException("Server not healthy on port " + port);
    }

    /** Starts stdio mode. */
    public StdioServer startStdio() throws Exception { return new StdioServer(launch(false, -1)); }

    @Override public void close() {
        for (Process process : processes) if (process.isAlive()) process.destroyForcibly();
        if (container != null) container.stop();
    }

    private Process launch(boolean http, int port) throws IOException {
        return launch(http, port, Map.of());
    }

    private Process launch(boolean http, int port, Map<String, String> extraEnvironment)
            throws IOException {
        String classpath = root.resolve("target").resolve("classes") + File.pathSeparator
                + System.getProperty("java.class.path", "");
        List<String> command = new ArrayList<>(List.of(
                Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-cp", classpath, pkg() + ".McpServer"));
        if (http) { command.add("--http"); command.add("--port"); command.add("" + port); }
        ProcessBuilder builder = new ProcessBuilder(command);
        builder.environment().put("DB_URL", dbUrl);
        builder.environment().put("DB_USER", dbUser);
        builder.environment().put("DB_PASSWORD", dbPassword);
        builder.environment().putAll(extraEnvironment);
        if (http) {
            builder.redirectErrorStream(true);
            builder.redirectOutput(ProcessBuilder.Redirect.appendTo(
                    root.getParent().resolve("http-server.log").toFile()));
        }
        Process process = builder.start();
        processes.add(process);
        return process;
    }

    private static boolean dockerAvailable() {
        try { return DockerClientFactory.instance().isDockerAvailable(); }
        catch (Throwable dockerFailure) { return false; }
    }

    private static void destroy(Process process) {
        process.destroyForcibly();
        try { process.waitFor(5, TimeUnit.SECONDS); }
        catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }

    /** HTTP status, raw body and parsed JSON body ({@code null} when empty or not JSON). */
    public record Response(int status, String body, JsonNode json) { }

    /** A generated server running in HTTP mode. */
    public static final class RunningHttp implements AutoCloseable {
        private final Process process;
        private final int port;
        private final HttpClient client =
                HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
        private final AtomicInteger nextId = new AtomicInteger();

        private RunningHttp(Process process, int port) { this.process = process; this.port = port; }

        public int port() { return port; }

        public Response post(String path, String body, Map<String, String> headers) {
            return send("POST", path, body, headers);
        }

        public Response get(String path, Map<String, String> headers) {
            return send("GET", path, null, headers);
        }

        /** Sends one JSON-RPC request to {@code /mcp} and returns the parsed response. */
        public JsonNode rpc(String method, JsonNode paramsOrNull) {
            ObjectNode request = MAPPER.createObjectNode();
            request.put("jsonrpc", "2.0");
            request.put("id", nextId.incrementAndGet());
            request.put("method", method);
            if (paramsOrNull != null) request.set("params", paramsOrNull);
            Response response = post("/mcp", request.toString(),
                    Map.of("Accept", "application/json, text/event-stream"));
            if (response.body() == null || response.body().isBlank()) return MAPPER.nullNode();
            if (response.json() == null) throw new IllegalStateException(
                    "Non-JSON response: " + response.body());
            return response.json();
        }

        /** Calls a tool through {@code tools/call} and returns the full response. */
        public JsonNode call(String tool, JsonNode argumentsObject) {
            ObjectNode params = MAPPER.createObjectNode();
            params.put("name", tool);
            params.set("arguments", argumentsObject == null
                    ? MAPPER.createObjectNode() : argumentsObject);
            return rpc("tools/call", params);
        }

        @Override public void close() { destroy(process); }

        private Response send(String method, String path, String body,
                Map<String, String> headers) {
            HttpRequest.Builder builder = HttpRequest.newBuilder(
                    URI.create("http://127.0.0.1:" + port + path));
            if (headers != null) headers.forEach(builder::header);
            if (body != null && (headers == null || headers.keySet().stream()
                    .noneMatch(name -> name.equalsIgnoreCase("Content-Type")))) {
                builder.header("Content-Type", "application/json");
            }
            HttpRequest.BodyPublisher publisher = body == null
                    ? HttpRequest.BodyPublishers.noBody()
                    : HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8);
            builder.method(method, publisher);
            try {
                HttpResponse<String> response = client.send(builder.build(),
                        HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
                String text = response.body();
                JsonNode json = null;
                if (text != null && !text.isBlank()) {
                    try { json = MAPPER.readTree(text); } catch (IOException ignored) { }
                }
                return new Response(response.statusCode(), text, json);
            } catch (IOException e) { throw new UncheckedIOException(e); }
            catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("Interrupted while calling the server", e);
            }
        }
    }

    /** A generated server running in stdio mode. */
    public static final class StdioServer implements AutoCloseable {
        private final Process process;
        private final OutputStream stdin;
        private final BlockingQueue<String> lines = new LinkedBlockingQueue<>();
        private final List<String> stderr = new CopyOnWriteArrayList<>();
        private volatile boolean eof;

        private StdioServer(Process process) {
            this.process = process;
            this.stdin = process.getOutputStream();
            Thread out = new Thread(this::readStdout, "mcp-stdio-out");
            out.setDaemon(true); out.start();
            Thread err = new Thread(this::readStderr, "mcp-stdio-err");
            err.setDaemon(true); err.start();
        }

        /** Writes one JSON line to stdin. */
        public void send(String jsonLine) {
            try {
                stdin.write((jsonLine + "\n").getBytes(StandardCharsets.UTF_8));
                stdin.flush();
            } catch (IOException e) { throw new UncheckedIOException(e); }
        }

        /** Reads one stdout line, or {@code null} on timeout or EOF. */
        public String readLine(Duration timeout) {
            try {
                String line = lines.poll(timeout.toNanos(), TimeUnit.NANOSECONDS);
                if (line != null) return line;
                return eof ? lines.poll() : null;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("Interrupted while reading from the server", e);
            }
        }

        /** Stderr lines seen so far. */
        public List<String> stderrLines() { return List.copyOf(stderr); }

        /** Closes stdin, waits for exit and returns the exit code ({@code -1} on timeout). */
        public int closeStdinAndWait(Duration timeout) {
            try { stdin.close(); } catch (IOException ignored) { }
            try {
                if (process.waitFor(timeout.toMillis(), TimeUnit.MILLISECONDS)) {
                    return process.exitValue();
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("Interrupted while waiting for the server", e);
            }
            process.destroyForcibly();
            return -1;
        }

        @Override public void close() { destroy(process); }

        private void readStdout() {
            try (var reader = new BufferedReader(
                    new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
                for (String line; (line = reader.readLine()) != null; ) lines.add(line);
            } catch (IOException ignored) { } finally { eof = true; }
        }

        private void readStderr() {
            try (var reader = new BufferedReader(
                    new InputStreamReader(process.getErrorStream(), StandardCharsets.UTF_8))) {
                for (String line; (line = reader.readLine()) != null; ) stderr.add(line);
            } catch (IOException ignored) { }
        }
    }
}
