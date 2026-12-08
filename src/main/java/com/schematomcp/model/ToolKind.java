package com.schematomcp.model;

/**
 * The kinds of read-only MCP tools the planner can emit.
 *
 * <p>The declaration order is significant: it is the tie-breaker used when tools for the same
 * table are ordered deterministically.</p>
 */
public enum ToolKind {

    /** Fetch a single row by its primary key. */
    GET_BY_PK,

    /** Fetch a single row by a unique, filterable column. */
    GET_BY_UNIQUE,

    /** List rows with pagination. */
    LIST,

    /** List rows filtered by a foreign key that points at another exposed table. */
    LIST_BY_FK,

    /** List rows filtered by an ordinary, filterable column. */
    LIST_BY_COLUMN
}
