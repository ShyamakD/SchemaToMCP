package com.schematomcp.gui.screens;

import com.schematomcp.db.ConnectionConfig;
import com.schematomcp.testclient.Exchange;
import com.schematomcp.testclient.McpTestClient;
import com.schematomcp.testclient.ServerProcess;
import com.schematomcp.testclient.ToolInfo;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import javafx.concurrent.Task;

/**
 * Owns the generated server process and its MCP client for the Test screen.
 *
 * <p>Startup runs in a {@link Task} on the supplied executor. Listener callbacks are delivered on
 * the JavaFX application thread because task lifecycle handlers run there.</p>
 */
final class ServerSession {

    private static final int TIMEOUT_SECONDS = 20;

    interface Listener {

        void onStarting();

        void onStarted(ServerProcess server, McpTestClient client, List<ToolInfo> tools);

        void onFailed(String message);

        void onStopped();
    }

    private final Consumer<String> log;
    private final Listener listener;
    private ExecutorService executor;
    private ServerProcess server;
    private McpTestClient client;
    private Task<Started> task;
    private boolean starting;

    ServerSession(Consumer<String> log, Listener listener) {
        this.log = log;
        this.listener = listener;
    }

    McpTestClient client() {
        return client;
    }

    boolean isRunning() {
        return server != null;
    }

    boolean isStarting() {
        return starting;
    }

    void start(ExecutorService executor, Path projectDir, String javaPackage,
               ConnectionConfig config) {
        if (server != null || starting) {
            return;
        }
        this.executor = executor;
        starting = true;
        listener.onStarting();
        AtomicReference<ServerProcess> startedRef = new AtomicReference<>();
        Task<Started> starter = new Task<>() {
            @Override
            protected Started call() throws Exception {
                ServerProcess started = ServerProcess.start(projectDir, javaPackage, config, log);
                startedRef.set(started);
                McpTestClient created = new McpTestClient(started.mcpUri());
                Exchange init = created.initialize().get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
                if (McpTestClient.isError(init.response())) {
                    throw new IOException("The server rejected the initialize request.");
                }
                created.notifyInitialized().get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
                Exchange listed = created.listTools().get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
                if (McpTestClient.isError(listed.response())) {
                    throw new IOException("The server returned an error when listing tools.");
                }
                return new Started(started, created, McpTestClient.parseTools(listed.response()));
            }
        };
        task = starter;
        starter.setOnSucceeded(event -> {
            starting = false;
            task = null;
            Started value = starter.getValue();
            server = value.server();
            client = value.client();
            listener.onStarted(value.server(), value.client(), value.tools());
        });
        starter.setOnFailed(event -> {
            starting = false;
            task = null;
            closeQuietly(startedRef.getAndSet(null));
            listener.onFailed(friendly(starter.getException()));
        });
        starter.setOnCancelled(event -> {
            starting = false;
            task = null;
            closeQuietly(startedRef.getAndSet(null));
            listener.onStopped();
        });
        executor.submit(starter);
    }

    void stopAsync() {
        ServerProcess current = server;
        server = null;
        client = null;
        listener.onStopped();
        closeQuietly(current);
    }

    void shutdown() {
        Task<Started> currentTask = task;
        task = null;
        if (currentTask != null && !currentTask.isDone()) {
            currentTask.cancel(true);
        }
        ServerProcess current = server;
        server = null;
        client = null;
        if (current != null) {
            try {
                current.close();
            } catch (RuntimeException ignored) {
                // Best-effort shutdown during window close.
            }
        }
    }

    private void closeQuietly(ServerProcess process) {
        if (process == null) {
            return;
        }
        Runnable close = () -> {
            try {
                process.close();
            } catch (RuntimeException ignored) {
                // Best-effort cleanup.
            }
        };
        if (executor != null) {
            try {
                executor.submit(close);
                return;
            } catch (RuntimeException ignored) {
                // Executor already shutting down; fall through to a direct close.
            }
        }
        close.run();
    }

    static String friendly(Throwable error) {
        if (error == null) {
            return "unknown error";
        }
        Throwable current = error;
        while (current.getCause() != null && current.getCause() != current) {
            current = current.getCause();
        }
        String message = current.getMessage();
        return message == null || message.isBlank() ? current.getClass().getSimpleName() : message;
    }

    private record Started(ServerProcess server, McpTestClient client, List<ToolInfo> tools) {
    }
}
