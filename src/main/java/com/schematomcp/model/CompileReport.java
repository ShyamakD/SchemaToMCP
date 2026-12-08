package com.schematomcp.model;

import java.util.List;

/**
 * Immutable result of compiling rendered sources in-process.
 *
 * @param ok          whether compilation succeeded
 * @param diagnostics human-readable compiler diagnostics; empty when compilation succeeded
 */
public record CompileReport(boolean ok, List<String> diagnostics) {

    /**
     * Creates an immutable report, replacing a {@code null} list with an empty one.
     */
    public CompileReport {
        diagnostics = diagnostics == null ? List.of() : List.copyOf(diagnostics);
    }
}
