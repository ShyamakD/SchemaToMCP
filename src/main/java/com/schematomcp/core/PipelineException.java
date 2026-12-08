package com.schematomcp.core;

import java.util.Objects;

/**
 * Checked failure raised by {@link GenerationPipeline}.
 *
 * <p>Every exception carries the stage that failed and the process exit code the CLI should
 * return: {@code 2} database connection error, {@code 3} validation failure, {@code 4} compile
 * failure, {@code 5} I/O failure and {@code 130} cancellation.</p>
 */
public class PipelineException extends Exception {

    private static final long serialVersionUID = 1L;

    private final Stage stage;
    private final int exitCode;

    /**
     * Creates a pipeline failure.
     *
     * @param stage    stage that failed
     * @param exitCode process exit code to report
     * @param message  human-readable failure message
     * @param cause    underlying cause, or {@code null}
     */
    public PipelineException(Stage stage, int exitCode, String message, Throwable cause) {
        super(message, cause);
        this.stage = Objects.requireNonNull(stage, "stage");
        this.exitCode = exitCode;
    }

    /**
     * Returns the stage that failed.
     *
     * @return the failing stage
     */
    public Stage stage() {
        return stage;
    }

    /**
     * Returns the process exit code for this failure.
     *
     * @return {@code 2}, {@code 3}, {@code 4}, {@code 5} or {@code 130}
     */
    public int exitCode() {
        return exitCode;
    }
}
