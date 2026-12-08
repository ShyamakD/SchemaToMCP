package com.schematomcp.ai;

/**
 * One tool whose AI-enhanced title or description differs from its deterministic text.
 *
 * @param toolName       name of the affected tool, unchanged by the AI step
 * @param oldTitle       title before enhancement
 * @param newTitle       title after enhancement
 * @param oldDescription description before enhancement
 * @param newDescription description after enhancement
 */
public record Change(String toolName, String oldTitle, String newTitle,
                     String oldDescription, String newDescription) {
}
