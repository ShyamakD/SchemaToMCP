package com.schematomcp.core;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.schematomcp.model.ToolPlan;
import com.schematomcp.plan.Selection;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Persisted plan file ({@code .schematomcp/plan.json}) holding everything needed to regenerate a
 * project except credentials.
 *
 * <p>The JDBC URL is sanitized on save: any {@code user:password@} userinfo and any
 * {@code password=...} query parameter are removed so a password can never reach disk.</p>
 *
 * @param specVersion version of the plan file format
 * @param jdbcUrl     JDBC URL without credentials
 * @param user        database user name (never a password)
 * @param schema      selected schema
 * @param selection   table and column selection
 * @param plan        planned tools, including user edits
 * @param output      output options
 */
public record PlanFile(String specVersion, String jdbcUrl, String user, String schema, Selection selection,
                       ToolPlan plan, OutputOptions output) {

    private static final ObjectMapper MAPPER =
            new ObjectMapper().enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS);

    /**
     * Sanitizes the URL and writes the plan as pretty-printed, deterministic JSON.
     *
     * @param file destination file
     * @param plan plan to save
     * @throws IOException when the file cannot be written
     */
    public static void save(Path file, PlanFile plan) throws IOException {
        Objects.requireNonNull(file, "file must not be null");
        Objects.requireNonNull(plan, "plan must not be null");
        PlanFile sanitized = new PlanFile(plan.specVersion(), sanitizeJdbcUrl(plan.jdbcUrl()), plan.user(),
                plan.schema(), plan.selection(), plan.plan(), plan.output());
        Path parent = file.toAbsolutePath().getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        MAPPER.writerWithDefaultPrettyPrinter().writeValue(file.toFile(), sanitized);
    }

    /**
     * Reads a plan file.
     *
     * @param file source file
     * @return the loaded plan
     * @throws IOException when the file cannot be read or parsed
     */
    public static PlanFile load(Path file) throws IOException {
        Objects.requireNonNull(file, "file must not be null");
        return MAPPER.readValue(file.toFile(), PlanFile.class);
    }

    /**
     * Removes userinfo and password query parameters from a JDBC URL.
     *
     * @param url original URL, possibly containing credentials
     * @return the sanitized URL; {@code null} when the input is {@code null}
     */
    public static String sanitizeJdbcUrl(String url) {
        if (url == null) {
            return null;
        }
        String result = stripUserInfo(url);
        int queryStart = result.indexOf('?');
        if (queryStart < 0) {
            return result;
        }
        String base = result.substring(0, queryStart);
        String query = result.substring(queryStart + 1);
        List<String> kept = new ArrayList<>();
        for (String parameter : query.split("&")) {
            if (!parameter.isEmpty() && !isPasswordParameter(parameter)) {
                kept.add(parameter);
            }
        }
        return kept.isEmpty() ? base : base + "?" + String.join("&", kept);
    }

    private static String stripUserInfo(String url) {
        int scheme = url.indexOf("://");
        if (scheme < 0) {
            return url;
        }
        int authorityStart = scheme + 3;
        int authorityEnd = authorityStart;
        while (authorityEnd < url.length() && "/?#".indexOf(url.charAt(authorityEnd)) < 0) {
            authorityEnd++;
        }
        int at = url.lastIndexOf('@', authorityEnd - 1);
        if (at < authorityStart) {
            return url;
        }
        return url.substring(0, authorityStart) + url.substring(at + 1);
    }

    private static boolean isPasswordParameter(String parameter) {
        int equals = parameter.indexOf('=');
        String key = equals < 0 ? parameter : parameter.substring(0, equals);
        return key.equalsIgnoreCase("password");
    }
}
