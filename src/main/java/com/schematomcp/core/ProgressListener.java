package com.schematomcp.core;

/**
 * Receives progress, log and lifecycle events from the generation engine.
 *
 * <p>Implementations are called from worker threads and MUST be thread-safe. The engine never
 * imports JavaFX; GUI adapters are responsible for marshalling events onto the UI thread.
 */
public interface ProgressListener {

    /** A listener that ignores every event. */
    public static final ProgressListener NOOP = new ProgressListener() {
        @Override
        public void stageStarted(Stage stage, int totalUnits) {
        }

        @Override
        public void unitCompleted(Stage stage, String unitName) {
        }

        @Override
        public void log(LogLevel level, String message) {
        }

        @Override
        public void stageFinished(Stage stage, StageResult result) {
        }
    };

    /**
     * Signals that a stage has started.
     *
     * @param stage      the stage
     * @param totalUnits the number of units the stage expects, or {@code 0} when unknown
     */
    void stageStarted(Stage stage, int totalUnits);

    /**
     * Signals that one unit of work within a stage has completed.
     *
     * @param stage    the stage
     * @param unitName a human-readable unit name, for example a table or tool name
     */
    void unitCompleted(Stage stage, String unitName);

    /**
     * Emits a log message.
     *
     * @param level   message severity
     * @param message the message text
     */
    void log(LogLevel level, String message);

    /**
     * Signals that a stage has finished.
     *
     * @param stage  the stage
     * @param result the final result
     */
    void stageFinished(Stage stage, StageResult result);
}
