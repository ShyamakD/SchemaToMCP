package com.schematomcp.history;

import com.fasterxml.jackson.annotation.JsonInclude;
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
 * <p>{@code displayName} is optional. Older history files do not contain it and load with a
 * {@code null} value; {@link #label()} then falls back to the generated server name.</p>
 *
 * @param name        display name of the generated server
 * @param outputDir   absolute, normalized output directory
 * @param planPath    absolute path of the generated plan file
 * @param jdbcUrl     JDBC URL with credentials removed
 * @param schema      selected schema
 * @param user        database user name (never a password)
 * @param toolCount   number of enabled tools in the generated server
 * @param generatedAt ISO-8601 instant when the project was generated
 * @param displayName optional user-chosen label shown in the projects list; may be {@code null}
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record HistoryEntry(String name, String outputDir, String planPath, String jdbcUrl, String schema,
                           String user, int toolCount, String generatedAt, String displayName) {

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
                PlanFile.sanitizeJdbcUrl(jdbcUrl), schema, user, toolCount, Instant.now().toString(),
                null);
    }

    /**
     * Returns the name shown for this project: the user-chosen display name when it is not
     * blank, otherwise the generated server name.
     *
     * @return the display label; may be {@code null} when the entry has no name at all
     */
    public String label() {
        return displayName == null || displayName.isBlank() ? name : displayName;
    }
}
