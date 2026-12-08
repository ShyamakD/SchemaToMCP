package com.schematomcp.model;

/**
 * Immutable description of one tool parameter.
 *
 * @param name         parameter name used in the JSON Schema
 * @param column       source column name, or {@code null} for synthesized parameters such as
 *                     {@code limit} and {@code offset}
 * @param type         resolved Java/JSON type of the parameter
 * @param required     whether the parameter must be supplied by the caller
 * @param description  human-readable description
 * @param minimum      inclusive minimum for integer parameters, or {@code null}
 * @param maximum      inclusive maximum for integer parameters, or {@code null}
 * @param defaultValue default value for optional parameters, or {@code null}
 */
public record ParamDef(String name, String column, ResolvedType type, boolean required, String description,
                       Integer minimum, Integer maximum, Integer defaultValue) {
}
