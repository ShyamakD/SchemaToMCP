package com.schematomcp.model;

import java.time.Duration;
import java.util.List;

/**
 * Immutable result of validating every enabled tool in a plan.
 *
 * @param checks one {@link QueryCheck} per validated tool
 */
public record ValidationReport(List<QueryCheck> checks) {

    /**
     * Creates an immutable report, replacing a {@code null} list with an empty one.
     */
    public ValidationReport {
        checks = checks == null ? List.of() : List.copyOf(checks);
    }

    /**
     * Reports whether every checked tool passed; vacuously {@code true} for an empty report.
     *
     * @return {@code true} when no check failed
     */
    public boolean allPassed() {
        return checks.stream().allMatch(QueryCheck::ok);
    }

    /**
     * Returns the checks that failed.
     *
     * @return an immutable list of failed checks in report order
     */
    public List<QueryCheck> failures() {
        return checks.stream().filter(check -> !check.ok()).toList();
    }

    /**
     * Estimates how long validating the same queries on a single thread would take.
     *
     * @return the sum of all per-query elapsed durations
     */
    public Duration sequentialEstimate() {
        Duration total = Duration.ZERO;
        for (QueryCheck check : checks) {
            total = total.plus(check.elapsed());
        }
        return total;
    }
}
