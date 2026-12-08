package com.schematomcp.core;

/**
 * Final outcome of a pipeline stage.
 */
public enum StageResult {
    /** The stage completed successfully. */
    SUCCESS,
    /** The stage failed. */
    FAILED,
    /** The stage was cancelled. */
    CANCELLED,
    /** The stage did not run. */
    SKIPPED
}
