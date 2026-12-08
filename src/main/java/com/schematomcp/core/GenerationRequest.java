package com.schematomcp.core;

import com.schematomcp.db.ConnectionConfig;
import com.schematomcp.plan.PlannerOptions;
import com.schematomcp.plan.Selection;

/**
 * Immutable description of one generation run through {@link GenerationPipeline}.
 *
 * <p>A request carries the database connection, the schema to introspect, the optional table
 * selection and naming options plus the output options. When {@code selection} is
 * {@code null} the pipeline uses the default selection for the introspected model.</p>
 *
 * @param config    database connection settings
 * @param schema    schema to introspect; {@code null} means the schema of {@code config}
 * @param selection table and column selection, or {@code null} for the defaults
 * @param options   server name and Java package naming options
 * @param output    output directory and generated-project options
 * @param dryRun    when {@code true} the pipeline stops after validation and writes nothing
 */
public record GenerationRequest(ConnectionConfig config, String schema, Selection selection,
                                PlannerOptions options, OutputOptions output, boolean dryRun) {
}
