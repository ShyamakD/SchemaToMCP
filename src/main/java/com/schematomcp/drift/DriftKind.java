package com.schematomcp.drift;

/**
 * Classification of schema drift impact on generated tools.
 */
public enum DriftKind {
    /** A change that can break an enabled generated tool. */
    BREAKING,
    /** A change that adds schema surface not yet exposed by tools. */
    ADDITIVE,
    /** A change with no direct breakage to enabled tool usage. */
    MINOR
}
