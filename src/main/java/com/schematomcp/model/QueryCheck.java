package com.schematomcp.model;

import java.time.Duration;

/**
 * Outcome of validating a single planned tool query with {@code EXPLAIN}.
 *
 * @param toolName name of the validated tool
 * @param ok       whether the query planned successfully
 * @param error    database error message when {@code ok} is {@code false}, otherwise {@code null}
 * @param elapsed  time spent validating this query
 */
public record QueryCheck(String toolName, boolean ok, String error, Duration elapsed) {

    /**
     * Creates an immutable check, replacing a {@code null} duration with {@link Duration#ZERO}.
     */
    public QueryCheck {
        elapsed = elapsed == null ? Duration.ZERO : elapsed;
    }
}
