package com.schematomcp.core;

/**
 * Severity of a progress log message.
 */
public enum LogLevel {
    /** Diagnostic detail. */
    DEBUG,
    /** Normal progress information. */
    INFO,
    /** A recoverable problem. */
    WARN,
    /** A failure. */
    ERROR
}
