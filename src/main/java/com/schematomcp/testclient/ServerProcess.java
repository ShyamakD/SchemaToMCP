package com.schematomcp.testclient;

import com.schematomcp.core.LogLevel;
import com.schematomcp.core.ProgressListener;
import com.schematomcp.core.Stage;
import com.schematomcp.core.StageResult;
import com.schematomcp.db.ConnectionConfig;
import com.schematomcp.io.DeleteTreeVisitor;
import com.schematomcp.model.CompileReport;
import com.schematomcp.validate.CompileChecker;
import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.stream.Stream;

/**
 * A generated MCP server running as a child JVM in HTTP mode.
 *
 * <p>{@link #start(Path, String, ConnectionConfig, Consumer)} compiles the generated sources into
 * a temporary directory, starts the server on a free loopback port and waits for its
 * {@code /health} endpoint to answer with HTTP 200. The generated project directory is never
 * modified. Closing the returned process stops the child JVM, removes the temporary compile
 * directory and unregisters the JVM shutdown hook.</p>
 */
public final class ServerProcess implements AutoCloseable {

    private static final Duration HEALTH_TIMEOUT = Duration.ofSeconds(15);
    private static final long HEALTH_POLL_MILLIS = 200L;
    private static final Duration STOP_GRACE = Duration.ofSeconds(3);
    private static final int RECENT_OUTPUT_LIMIT = 40;

    private final Path tempDir;
    private final Process process;
    private final int port;
    private final Thread shutdownHook;
    private final AtomicBoolean stopped = new AtomicBoolean(false);
    private final AtomicBoolean shutdownHookRemoved = new AtomicBoolean(false);

    private ServerProcess(Path tempDir, Process process, int port) {
        this.tempDir = tempDir;
        this.process = process;
        this.port = port;
        this.shutdownHook = new Thread(this::stopProcess, "schematomcp-server-shutdown");
    }

    /**
     * Compiles a generated project into a temporary directory and starts its HTTP server.
     *
     * @param projectDir  root of the generated Maven project
     * @param javaPackage Java package of the generated {@code McpServer}
     * @param config      database connection settings passed to the child JVM
     * @param output      consumer for merged stdout and stderr lines; may be {@code null}
     * @return the running server process
     * @throws IOException if the sources cannot be compiled or the server does not become healthy
     */
    public static ServerProcess start(Path projectDir, String javaPackage, ConnectionConfig config,
                                      Consumer<String> output) throws IOException {
        Objects.requireNonNull(projectDir, "projectDir");
        Objects.requireNonNull(javaPackage, "javaPackage");
        Objects.requireNonNull(config, "config");
        Consumer<String> sink = output == null ? line -> { } : output;

        Path tempDir = Files.createTempDirectory("schematomcp-server-");
        Process process = null;
        try {
            Path sourceRoot = projectDir.resolve("src").resolve("main").resolve("java");
            Path tempSourceRoot = tempDir.resolve("src").resolve("main").resolve("java");
            copySources(sourceRoot, tempSourceRoot);

            CompileReport report = new CompileChecker().check(tempDir, compileListener(sink));
            if (!report.ok()) {
                throw new IOException("Compilation failed:\n"
                        + String.join("\n", report.diagnostics()));
            }
            Path classesDir = tempDir.resolve("target").resolve("classes");
            if (!Files.isDirectory(classesDir)) {
                throw new IOException("Compilation produced no classes; a JDK is required to test "
                        + "the generated server");
            }

            int port = freePort();
            process = launch(classesDir, javaPackage, config, port, tempDir);
            OutputBuffer recent = new OutputBuffer(RECENT_OUTPUT_LIMIT);
            startOutputPump(process, sink, recent);
            awaitHealthy(process, port, recent);

            ServerProcess server = new ServerProcess(tempDir, process, port);
            server.registerShutdownHook();
            return server;
        } catch (IOException | RuntimeException e) {
            if (process != null) {
                process.destroyForcibly();
                try {
                    process.waitFor(1, TimeUnit.SECONDS);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                }
            }
            try {
                DeleteTreeVisitor.deleteRecursively(tempDir);
            } catch (IOException ignored) {
            }
            if (e instanceof IOException ioException) {
                throw ioException;
            }
            String message = e.getMessage() == null
                    ? "Could not start the generated server" : e.getMessage();
            throw new IOException(message, e);
        }
    }

    /**
     * Returns the free loopback port the child server listens on.
     *
     * @return the port number
     */
    public int port() {
        return port;
    }

    /**
     * Returns the absolute URL of the MCP endpoint.
     *
     * @return {@code http://127.0.0.1:<port>/mcp}
     */
    public URI mcpUri() {
        return URI.create("http://127.0.0.1:" + port + "/mcp");
    }

    /**
     * Reports whether the child JVM is still running.
     *
     * @return {@code true} until the process exits or this instance is closed
     */
    public boolean isAlive() {
        return !stopped.get() && process.isAlive();
    }

    /**
     * Stops the child JVM, removes the temporary compile directory and unregisters the shutdown
     * hook. Calling this method more than once has no additional effect.
     */
    @Override
    public void close() {
        removeShutdownHook();
        stopProcess();
        try {
            DeleteTreeVisitor.deleteRecursively(tempDir);
        } catch (IOException ignored) {
        }
    }

    private void registerShutdownHook() {
        Runtime.getRuntime().addShutdownHook(shutdownHook);
    }

    private void removeShutdownHook() {
        if (!shutdownHookRemoved.compareAndSet(false, true)) {
            return;
        }
        try {
            Runtime.getRuntime().removeShutdownHook(shutdownHook);
        } catch (IllegalStateException | SecurityException ignored) {
        }
    }

    private void stopProcess() {
        if (!stopped.compareAndSet(false, true)) {
            return;
        }
        process.destroy();
        try {
            if (!process.waitFor(STOP_GRACE.toMillis(), TimeUnit.MILLISECONDS)) {
                process.destroyForcibly();
                process.waitFor(STOP_GRACE.toMillis(), TimeUnit.MILLISECONDS);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            process.destroyForcibly();
        }
    }

    private static void copySources(Path sourceRoot, Path targetRoot) throws IOException {
        if (!Files.isDirectory(sourceRoot)) {
            throw new IOException("No generated Java sources under " + sourceRoot);
        }
        List<Path> sources;
        try (Stream<Path> stream = Files.walk(sourceRoot)) {
            sources = stream.filter(Files::isRegularFile)
                    .filter(path -> path.getFileName().toString().endsWith(".java"))
                    .toList();
        }
        if (sources.isEmpty()) {
            throw new IOException("No generated Java sources under " + sourceRoot);
        }
        Files.createDirectories(targetRoot);
        for (Path source : sources) {
            Path destination = targetRoot.resolve(sourceRoot.relativize(source));
            Files.createDirectories(destination.getParent());
            Files.copy(source, destination, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static int freePort() throws IOException {
        try (ServerSocket socket = new ServerSocket(0)) {
            socket.setReuseAddress(true);
            return socket.getLocalPort();
        }
    }

    private static Process launch(Path classesDir, String javaPackage, ConnectionConfig config,
                                  int port, Path workDir) throws IOException {
        String java = Path.of(System.getProperty("java.home"), "bin", "java").toString();
        String classPath = classesDir + File.pathSeparator
                + System.getProperty("java.class.path", "");
        List<String> command = List.of(java, "-cp", classPath, javaPackage + ".McpServer",
                "--http", "--port", Integer.toString(port));
        ProcessBuilder builder = new ProcessBuilder(command);
        builder.directory(workDir.toFile());
        builder.redirectErrorStream(true);
        Map<String, String> environment = builder.environment();
        environment.put("DB_URL", config.jdbcUrl());
        environment.put("DB_USER", config.user());
        environment.put("DB_PASSWORD", new String(config.password()));
        environment.put("MCP_HTTP_HOST", "127.0.0.1");
        return builder.start();
    }

    private static void startOutputPump(Process process, Consumer<String> sink,
                                        OutputBuffer recent) {
        Thread thread = new Thread(() -> {
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    recent.add(line);
                    try {
                        sink.accept(line);
                    } catch (RuntimeException ignored) {
                    }
                }
            } catch (IOException ignored) {
            }
        }, "schematomcp-server-output");
        thread.setDaemon(true);
        thread.start();
    }

    private static void awaitHealthy(Process process, int port, OutputBuffer recent)
            throws IOException {
        URI health = URI.create("http://127.0.0.1:" + port + "/health");
        HttpClient client = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(500))
                .build();
        long deadline = System.nanoTime() + HEALTH_TIMEOUT.toNanos();
        IOException lastFailure = null;
        while (System.nanoTime() < deadline) {
            if (!process.isAlive()) {
                sleepQuietly();
                throw new IOException(
                        "Server process exited before it became healthy." + recent.tailSuffix());
            }
            try {
                HttpRequest request = HttpRequest.newBuilder(health)
                        .timeout(Duration.ofMillis(1000))
                        .GET()
                        .build();
                HttpResponse<Void> response =
                        client.send(request, HttpResponse.BodyHandlers.discarding());
                if (response.statusCode() == 200) {
                    return;
                }
            } catch (IOException e) {
                lastFailure = e;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IOException("Interrupted while waiting for the server", e);
            }
            try {
                Thread.sleep(HEALTH_POLL_MILLIS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IOException("Interrupted while waiting for the server", e);
            }
        }
        String detail = lastFailure == null || lastFailure.getMessage() == null
                ? "" : " (" + lastFailure.getMessage() + ")";
        throw new IOException("Server did not become healthy within "
                + HEALTH_TIMEOUT.toSeconds() + " seconds" + detail + recent.tailSuffix());
    }

    private static void sleepQuietly() {
        try {
            Thread.sleep(150L);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static ProgressListener compileListener(Consumer<String> sink) {
        return new ProgressListener() {
            @Override
            public void stageStarted(Stage stage, int totalUnits) {
            }

            @Override
            public void unitCompleted(Stage stage, String unitName) {
            }

            @Override
            public void log(LogLevel level, String message) {
                if (message != null) {
                    try {
                        sink.accept("[" + level + "] " + message);
                    } catch (RuntimeException ignored) {
                    }
                }
            }

            @Override
            public void stageFinished(Stage stage, StageResult result) {
            }
        };
    }

    private static final class OutputBuffer {

        private final int limit;
        private final Deque<String> lines = new ArrayDeque<>();

        private OutputBuffer(int limit) {
            this.limit = limit;
        }

        private synchronized void add(String line) {
            lines.addLast(line);
            while (lines.size() > limit) {
                lines.removeFirst();
            }
        }

        private synchronized List<String> tail() {
            return new ArrayList<>(lines);
        }

        private String tailSuffix() {
            List<String> tail = tail();
            if (tail.isEmpty()) {
                return "";
            }
            return "\nLast output:\n" + String.join("\n", tail);
        }
    }
}
