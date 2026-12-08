package com.schematomcp.core;

/**
 * Stages of the generation pipeline, in execution order.
 */
public enum Stage {
    /** Read the database schema. */
    INTROSPECT,
    /** Build the deterministic tool plan. */
    PLAN,
    /** Optionally improve tool descriptions with AI. */
    ENHANCE,
    /** Validate generated SQL with {@code EXPLAIN}. */
    VALIDATE,
    /** Render project files into the staging directory. */
    RENDER,
    /** Compile the rendered sources in-process. */
    COMPILE,
    /** Atomically publish the staging directory to the output target. */
    PUBLISH
}
