package com.schematomcp.gui;

import com.schematomcp.core.LogLevel;
import com.schematomcp.core.ProgressListener;
import com.schematomcp.core.Stage;
import com.schematomcp.core.StageResult;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.DoubleConsumer;
import javafx.application.Platform;

/**
 * Adapts engine {@link ProgressListener} callbacks onto the JavaFX application thread.
 *
 * <p>The engine may call this listener from any worker thread. Every message, progress and log
 * update is forwarded with {@link Platform#runLater(Runnable)} so FX controls can be bound
 * safely.
 */
public final class FxProgressAdapter implements ProgressListener {

    private final Consumer<String> messageSink;
    private final DoubleConsumer progressSink;
    private final BiConsumer<LogLevel, String> logSink;
    private final AtomicInteger totalUnits = new AtomicInteger();
    private final AtomicInteger doneUnits = new AtomicInteger();

    /**
     * Creates an adapter that forwards progress to the given sinks.
     *
     * @param messageSink  receives human-readable status messages
     * @param progressSink receives progress values between 0 and 1
     * @param logSink      receives log level and message pairs
     * @throws NullPointerException if any sink is {@code null}
     */
    public FxProgressAdapter(Consumer<String> messageSink, DoubleConsumer progressSink,
                             BiConsumer<LogLevel, String> logSink) {
        this.messageSink = Objects.requireNonNull(messageSink, "messageSink");
        this.progressSink = Objects.requireNonNull(progressSink, "progressSink");
        this.logSink = Objects.requireNonNull(logSink, "logSink");
    }

    @Override
    public void stageStarted(Stage stage, int totalUnits) {
        this.totalUnits.set(Math.max(0, totalUnits));
        this.doneUnits.set(0);
        String message = stageLabel(stage) + " started";
        runLater(() -> {
            messageSink.accept(message);
            progressSink.accept(0.0);
        });
    }

    @Override
    public void unitCompleted(Stage stage, String unitName) {
        int total = Math.max(0, totalUnits.get());
        int done = doneUnits.incrementAndGet();
        double progress = total <= 0 ? 0.0 : Math.min(1.0, (double) done / (double) total);
        String name = unitName == null ? "" : unitName;
        String message;
        if (stage == Stage.INTROSPECT) {
            message = "Reading table " + done + " of " + total + ": " + name;
        } else {
            message = stageLabel(stage) + " " + done + " of " + total + ": " + name;
        }
        runLater(() -> {
            messageSink.accept(message);
            progressSink.accept(progress);
        });
    }

    @Override
    public void log(LogLevel level, String message) {
        LogLevel safeLevel = level == null ? LogLevel.INFO : level;
        String safeMessage = message == null ? "" : message;
        runLater(() -> logSink.accept(safeLevel, safeMessage));
    }

    @Override
    public void stageFinished(Stage stage, StageResult result) {
        StageResult safeResult = result == null ? StageResult.FAILED : result;
        String message = stageLabel(stage) + " " + resultLabel(safeResult);
        double progress = safeResult == StageResult.SUCCESS ? 1.0 : currentProgress();
        runLater(() -> {
            messageSink.accept(message);
            progressSink.accept(progress);
        });
    }

    private double currentProgress() {
        int total = totalUnits.get();
        if (total <= 0) {
            return 0.0;
        }
        return Math.min(1.0, (double) doneUnits.get() / (double) total);
    }

    private static void runLater(Runnable action) {
        if (Platform.isFxApplicationThread()) {
            action.run();
        } else {
            Platform.runLater(action);
        }
    }

    private static String stageLabel(Stage stage) {
        if (stage == null) {
            return "Stage";
        }
        return switch (stage) {
            case INTROSPECT -> "Introspect";
            case PLAN -> "Plan";
            case ENHANCE -> "Enhance";
            case VALIDATE -> "Validate";
            case RENDER -> "Render";
            case COMPILE -> "Compile";
            case PUBLISH -> "Publish";
        };
    }

    private static String resultLabel(StageResult result) {
        return switch (result) {
            case SUCCESS -> "finished";
            case FAILED -> "failed";
            case CANCELLED -> "cancelled";
            case SKIPPED -> "skipped";
        };
    }
}
