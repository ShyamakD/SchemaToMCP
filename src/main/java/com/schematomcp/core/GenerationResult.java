package com.schematomcp.core;

import com.schematomcp.model.CompileReport;
import com.schematomcp.model.ToolPlan;
import com.schematomcp.model.ValidationReport;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

/**
 * Immutable outcome of a successful {@link GenerationPipeline#run} call.
 *
 * <p>For a dry run {@code outputDir} is {@code null}, {@code fileCount} is {@code 0} and the
 * compile report only contains a "skipped" note.</p>
 *
 * @param plan       the generated tool plan
 * @param validation validation report for every enabled tool
 * @param compile    compile report; never {@code null}
 * @param outputDir  published output directory, or {@code null} for a dry run
 * @param backupDir  backup of a replaced output directory, or {@code null} when none was made
 * @param fileCount  number of files in the published project (rendered files, plan, snapshot and manifest)
 * @param total      wall-clock time of the whole run
 * @param warnings   planner and pipeline warnings
 */
public record GenerationResult(ToolPlan plan, ValidationReport validation, CompileReport compile,
                               Path outputDir, Path backupDir, int fileCount, Duration total,
                               List<String> warnings) {

    /**
     * Creates an immutable result, replacing a {@code null} warning list with an empty one.
     */
    public GenerationResult {
        warnings = warnings == null ? List.of() : List.copyOf(warnings);
    }
}
