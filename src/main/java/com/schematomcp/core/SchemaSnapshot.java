package com.schematomcp.core;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.schematomcp.model.ColumnInfo;
import com.schematomcp.model.ForeignKeyInfo;
import com.schematomcp.model.IndexInfo;
import com.schematomcp.model.SchemaModel;
import com.schematomcp.model.TableInfo;
import com.schematomcp.model.UniqueConstraintInfo;
import com.schematomcp.plan.Selection;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Persists a canonical snapshot of a {@link SchemaModel} under {@code .schematomcp/schema.json}.
 *
 * <p>Snapshots are normalized before saving so volatile fields such as row counts and product
 * version do not cause false drift. Fingerprints are computed from the same normalized JSON.</p>
 */
public final class SchemaSnapshot {

    /** Relative path of the snapshot inside a generated project. */
    public static final Path PATH = Path.of(".schematomcp", "schema.json");

    private static final ObjectMapper MAPPER =
            new ObjectMapper().enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS);

    private SchemaSnapshot() {
    }

    /**
     * Returns a copy of the model with every hidden column removed.
     *
     * <p>The snapshot is written into the generated project, so it must never contain the name
     * of a hidden column: doing so would leak a secret such as {@code customers.password_hash}
     * even though the generated tools never select it. Columns hidden by the selection are
     * therefore removed, and so are any unique constraints, indexes or foreign keys that mention
     * them. All other tables, columns and constraints are returned unchanged.</p>
     *
     * @param model     schema model to filter
     * @param selection selection holding the hidden columns; {@code null} returns the model as-is
     * @return a filtered model, or the original model when the selection is {@code null}
     */
    public static SchemaModel withoutHidden(SchemaModel model, Selection selection) {
        Objects.requireNonNull(model, "model must not be null");
        if (selection == null) {
            return model;
        }
        List<TableInfo> tables = new ArrayList<>();
        if (model.tables() != null) {
            for (TableInfo table : model.tables()) {
                if (table == null) {
                    continue;
                }
                Set<String> hidden = selection.hidden(table.name());
                if (hidden.isEmpty()) {
                    tables.add(table);
                    continue;
                }
                List<ColumnInfo> columns = new ArrayList<>();
                for (ColumnInfo column : table.columns()) {
                    if (column != null && !hidden.contains(column.name())) {
                        columns.add(column);
                    }
                }
                List<UniqueConstraintInfo> uniqueConstraints = new ArrayList<>();
                for (UniqueConstraintInfo constraint : table.uniqueConstraints()) {
                    if (constraint != null && !referencesAny(constraint.columns(), hidden)) {
                        uniqueConstraints.add(constraint);
                    }
                }
                List<IndexInfo> indexes = new ArrayList<>();
                for (IndexInfo index : table.indexes()) {
                    if (index != null && !referencesAny(index.columns(), hidden)) {
                        indexes.add(index);
                    }
                }
                tables.add(new TableInfo(table.name(), table.comment(), columns, table.primaryKey(),
                        uniqueConstraints, indexes, table.estimatedRows()));
            }
        }
        List<ForeignKeyInfo> foreignKeys = new ArrayList<>();
        if (model.foreignKeys() != null) {
            for (ForeignKeyInfo fk : model.foreignKeys()) {
                if (fk == null) {
                    continue;
                }
                if (referencesAny(fk.fromColumns(), selection.hidden(fk.fromTable()))) {
                    continue;
                }
                if (referencesAny(fk.toColumns(), selection.hidden(fk.toTable()))) {
                    continue;
                }
                foreignKeys.add(fk);
            }
        }
        return new SchemaModel(model.databaseProductVersion(), model.schemaName(), tables, foreignKeys);
    }

    private static boolean referencesAny(List<String> columns, Set<String> hidden) {
        if (hidden.isEmpty() || columns == null) {
            return false;
        }
        for (String column : columns) {
            if (hidden.contains(column)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Removes hidden columns and normalizes the model, then writes it as pretty-printed JSON.
     *
     * @param file      destination file
     * @param model     schema model to persist
     * @param selection selection holding the hidden columns to omit, or {@code null} to keep all
     * @throws IOException when the file cannot be written
     */
    public static void save(Path file, SchemaModel model, Selection selection) throws IOException {
        Objects.requireNonNull(file, "file must not be null");
        Objects.requireNonNull(model, "model must not be null");
        SchemaModel normalized = normalize(withoutHidden(model, selection));
        Path parent = file.toAbsolutePath().getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        MAPPER.writerWithDefaultPrettyPrinter().writeValue(file.toFile(), normalized);
    }

    /**
     * Reads a snapshot from disk.
     *
     * @param file source file
     * @return the loaded schema model
     * @throws IOException when the file cannot be read or parsed
     */
    public static SchemaModel load(Path file) throws IOException {
        Objects.requireNonNull(file, "file must not be null");
        return MAPPER.readValue(file.toFile(), SchemaModel.class);
    }

    /**
     * Loads the snapshot from {@code projectDir/.schematomcp/schema.json} when present.
     *
     * @param projectDir generated project directory
     * @return the loaded schema model, or empty when the snapshot does not exist
     * @throws IOException when the file exists but cannot be read or parsed
     */
    public static Optional<SchemaModel> loadIfPresent(Path projectDir) throws IOException {
        Objects.requireNonNull(projectDir, "projectDir must not be null");
        Path file = projectDir.resolve(PATH);
        if (!Files.isRegularFile(file)) {
            return Optional.empty();
        }
        return Optional.of(load(file));
    }

    /**
     * Returns the lowercase hex SHA-256 fingerprint of the normalized model JSON.
     *
     * @param model schema model
     * @return hex fingerprint
     */
    public static String fingerprint(SchemaModel model) {
        Objects.requireNonNull(model, "model must not be null");
        SchemaModel normalized = normalize(model);
        try {
            byte[] json = MAPPER.writeValueAsBytes(normalized);
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(json);
            StringBuilder hex = new StringBuilder(hash.length * 2);
            for (byte b : hash) {
                hex.append(String.format("%02x", b));
            }
            return hex.toString();
        } catch (IOException e) {
            throw new IllegalStateException("Failed to serialize schema model", e);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 not available", e);
        }
    }

    /**
     * Normalizes a schema model for stable persistence and comparison.
     *
     * @param model original model
     * @return normalized copy
     */
    public static SchemaModel normalize(SchemaModel model) {
        Objects.requireNonNull(model, "model must not be null");
        List<TableInfo> tables = new ArrayList<>();
        if (model.tables() != null) {
            for (TableInfo table : model.tables()) {
                if (table == null) {
                    continue;
                }
                tables.add(new TableInfo(table.name(), table.comment(), table.columns(),
                        table.primaryKey(), table.uniqueConstraints(), table.indexes(), -1L));
            }
            tables.sort(Comparator.comparing(TableInfo::name,
                    Comparator.nullsLast(String.CASE_INSENSITIVE_ORDER)));
        }
        List<ForeignKeyInfo> foreignKeys = new ArrayList<>();
        if (model.foreignKeys() != null) {
            for (ForeignKeyInfo fk : model.foreignKeys()) {
                if (fk != null) {
                    foreignKeys.add(fk);
                }
            }
            foreignKeys.sort(Comparator.comparing(ForeignKeyInfo::name,
                            Comparator.nullsLast(String.CASE_INSENSITIVE_ORDER))
                    .thenComparing(ForeignKeyInfo::fromTable,
                            Comparator.nullsLast(String.CASE_INSENSITIVE_ORDER)));
        }
        return new SchemaModel(null, model.schemaName(), tables, foreignKeys);
    }
}
