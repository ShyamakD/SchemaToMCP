package com.schematomcp.app;

import com.schematomcp.core.LogLevel;
import com.schematomcp.core.ProgressListener;
import com.schematomcp.core.Stage;
import com.schematomcp.core.StageResult;
import java.io.PrintStream;
import java.util.EnumMap;
import java.util.Map;
import java.util.Objects;

/**
 * Plain-text {@link ProgressListener} for the headless CLI.
 *
 * <p>Stage progress is written to stderr as lines such as
 * {@code [VALIDATE] 3/16 get_customer_by_id [###---------------] 19%}, log messages are prefixed
 * with their level and stage completion is reported with its result. All methods are
 * synchronized so worker threads can call them safely.</p>
 */
public final class TextProgressListener implements ProgressListener {

    private static final int BAR_WIDTH = 20;

    private final PrintStream err;
    private final Map<Stage, Integer> totals = new EnumMap<>(Stage.class);
    private final Map<Stage, Integer> completed = new EnumMap<>(Stage.class);

    /**
     * Creates a listener that writes to standard error.
     */
    public TextProgressListener() {
        this(System.err);
    }

    /**
     * Creates a listener that writes to the given stream.
     *
     * @param err target stream, usually {@link System#err}
     * @throws NullPointerException if {@code err} is {@code null}
     */
    public TextProgressListener(PrintStream err) {
        this.err = Objects.requireNonNull(err, "err must not be null");
    }

    @Override
    public synchronized void stageStarted(Stage stage, int totalUnits) {
        totals.put(stage, totalUnits);
        completed.put(stage, 0);
        err.println("[" + stage + "] started"
                + (totalUnits > 0 ? " (" + describeUnits(totalUnits) + ")" : ""));
    }

    @Override
    public synchronized void unitCompleted(Stage stage, String unitName) {
        int done = completed.merge(stage, 1, Integer::sum);
        int total = totals.getOrDefault(stage, 0);
        if (total <= 0) {
            // Unknown total: show a running count instead of a misleading "n/0 ... 0%".
            err.println("[" + stage + "] " + done + " " + unitName);
            return;
        }
        err.println("[" + stage + "] " + done + "/" + total + " " + unitName + " "
                + bar(done, total));
    }

    @Override
    public synchronized void log(LogLevel level, String message) {
        err.println(level + " " + message);
    }

    @Override
    public synchronized void stageFinished(Stage stage, StageResult result) {
        err.println("[" + stage + "] " + result);
    }

    private static String bar(int done, int total) {
        int filled = total <= 0 ? 0 : Math.round(BAR_WIDTH * Math.min(done, total) / (float) total);
        StringBuilder builder = new StringBuilder("[");
        for (int i = 0; i < BAR_WIDTH; i++) {
            builder.append(i < filled ? '#' : '-');
        }
        builder.append("] ");
        int percent = total <= 0 ? 0 : Math.round(100f * Math.min(done, total) / total);
        builder.append(percent).append('%');
        return builder.toString();
    }

    private static String describeUnits(int totalUnits) {
        return totalUnits + (totalUnits == 1 ? " unit" : " units");
    }
}
