package com.schematomcp.history;

import com.schematomcp.core.PlanFile;
import java.nio.file.Path;
import java.time.Instant;

/**
 * One remembered project in the per-user history file.
 *
 * <p>The JDBC URL is stored without credentials: the saved value is sanitized with the same
 * helper used for plan files, so neither userinfo nor a {@code password} query parameter can
 * reach the history file.</p>
 *
 * @param name        display name of the generated server
 * @param outputDir   absolute, normalized output directory
 * @param planPath    absolute path of the generated plan file
 * @param jdbcUrl     JDBC URL with credentials removed
 * @param schema      selected schema
 * @param user        database user name (never a password)
 * @param toolCount   number of enabled tools in the generated server
 * @param generatedAt ISO-8601 instant when the project was generated
 */
public record HistoryEntry(String name, String outputDir, String planPath, String jdbcUrl, String schema,
                           String user, int toolCount, String generatedAt) {

    /**
     * Creates an entry for a newly generated project.
     *
     * @param serverName name of the generated server
     * @param outputDir  output directory of the generated project
     * @param jdbcUrl    JDBC URL, possibly containing credentials
     * @param schema     selected schema
     * @param user       database user name
     * @param toolCount  number of enabled tools
     * @return the history entry with a sanitized URL and the current timestamp
     */
    public static HistoryEntry from(String serverName, Path outputDir, String jdbcUrl, String schema,
                                    String user, int toolCount) {
        Path absolute = outputDir.toAbsolutePath().normalize();
        return new HistoryEntry(serverName, absolute.toString(),
                absolute.resolve(".schematomcp").resolve("plan.json").toString(),
                PlanFile.sanitizeJdbcUrl(jdbcUrl), schema, user, toolCount, Instant.now().toString());
    }
}
