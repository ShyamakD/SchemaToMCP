package com.schematomcp.core;

import static org.assertj.core.api.Assertions.assertThat;

import com.schematomcp.model.ColumnInfo;
import com.schematomcp.model.ForeignKeyInfo;
import com.schematomcp.model.IndexInfo;
import com.schematomcp.model.SchemaModel;
import com.schematomcp.model.TableInfo;
import com.schematomcp.model.UniqueConstraintInfo;
import com.schematomcp.plan.Selection;
import com.schematomcp.plan.ShopFixture;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Types;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Unit tests for {@link SchemaSnapshot}: fingerprint stability, hidden-column filtering and the
 * save/load round-trip.
 */
class SchemaSnapshotTest {

    @TempDir
    Path tempDir;

    @Test
    void fingerprintIgnoresVolatileFieldsAndOrdering() {
        SchemaModel base = ShopFixture.model();

        List<TableInfo> reordered = new ArrayList<>(base.tables());
        Collections.reverse(reordered);
        List<TableInfo> withRowCounts = new ArrayList<>();
        for (TableInfo table : reordered) {
            withRowCounts.add(new TableInfo(table.name(), table.comment(), table.columns(),
                    table.primaryKey(), table.uniqueConstraints(), table.indexes(), 1234L));
        }
        List<ForeignKeyInfo> reversedForeignKeys = new ArrayList<>(base.foreignKeys());
        Collections.reverse(reversedForeignKeys);
        SchemaModel other = new SchemaModel("PostgreSQL 99.9", "public", withRowCounts,
                reversedForeignKeys);

        assertThat(SchemaSnapshot.fingerprint(other))
                .isEqualTo(SchemaSnapshot.fingerprint(base));
    }

    @Test
    void fingerprintChangesWhenAColumnTypeChanges() {
        SchemaModel base = ShopFixture.model();
        TableInfo customers = table(base, "customers");
        List<ColumnInfo> columns = new ArrayList<>();
        for (ColumnInfo column : customers.columns()) {
            columns.add(column.name().equals("email")
                    ? new ColumnInfo(column.name(), column.ordinal(), "text", Types.VARCHAR,
                            column.nullable(), column.hasDefault(), null, column.comment(),
                            column.enumValues())
                    : column);
        }
        SchemaModel changed = replaceTable(base, new TableInfo(customers.name(),
                customers.comment(), columns, customers.primaryKey(),
                customers.uniqueConstraints(), customers.indexes(), customers.estimatedRows()));

        assertThat(SchemaSnapshot.fingerprint(changed))
                .isNotEqualTo(SchemaSnapshot.fingerprint(base));
    }

    @Test
    void withoutHiddenRemovesHiddenColumnsAndTheirConstraints() {
        TableInfo users = new TableInfo("users", null,
                List.of(column("id", "int8"), column("secret", "text"),
                        column("name", "varchar")),
                List.of("id"),
                List.of(new UniqueConstraintInfo("users_secret_key", List.of("secret")),
                        new UniqueConstraintInfo("users_name_key", List.of("name"))),
                List.of(new IndexInfo("idx_users_secret", List.of("secret"), false),
                        new IndexInfo("idx_users_name", List.of("name"), false)),
                -1L);
        TableInfo audits = new TableInfo("audits", null,
                List.of(column("id", "int8"), column("user_secret", "text")),
                List.of("id"), List.of(), List.of(), -1L);
        SchemaModel model = new SchemaModel("16.2", "public", List.of(users, audits),
                List.of(
                        new ForeignKeyInfo("audits_secret_fkey", "audits", List.of("user_secret"),
                                "users", List.of("secret")),
                        new ForeignKeyInfo("audits_id_fkey", "audits", List.of("id"),
                                "users", List.of("id"))));
        Selection selection = new Selection("public",
                Map.of("users", new com.schematomcp.plan.TableSelection(true,
                        Set.of("secret"), Set.of())));

        SchemaModel filtered = SchemaSnapshot.withoutHidden(model, selection);

        TableInfo filteredUsers = table(filtered, "users");
        assertThat(filteredUsers.columns()).extracting(ColumnInfo::name)
                .containsExactly("id", "name");
        assertThat(filteredUsers.uniqueConstraints())
                .extracting(UniqueConstraintInfo::name).containsExactly("users_name_key");
        assertThat(filteredUsers.indexes())
                .extracting(IndexInfo::name).containsExactly("idx_users_name");
        assertThat(filtered.foreignKeys())
                .extracting(ForeignKeyInfo::name).containsExactly("audits_id_fkey");
        assertThat(filtered.databaseProductVersion()).isEqualTo("16.2");

        assertThat(SchemaSnapshot.withoutHidden(model, null)).isSameAs(model);
    }

    @Test
    void saveThenLoadRoundTripsWithoutHiddenSecretsOrRowCounts() throws Exception {
        SchemaModel model = ShopFixture.model();
        Selection selection = Selection.defaults(model);
        Path file = tempDir.resolve("nested/schema.json");

        SchemaSnapshot.save(file, model, selection);

        String text = Files.readString(file);
        assertThat(text).doesNotContain("password_hash");
        SchemaModel loaded = SchemaSnapshot.load(file);
        assertThat(loaded).isEqualTo(
                SchemaSnapshot.normalize(SchemaSnapshot.withoutHidden(model, selection)));
        assertThat(table(loaded, "customers").columns())
                .extracting(ColumnInfo::name).doesNotContain("password_hash");
        assertThat(loaded.tables()).allSatisfy(table ->
                assertThat(table.estimatedRows()).isEqualTo(-1L));
    }

    private static ColumnInfo column(String name, String pgType) {
        return new ColumnInfo(name, 1, pgType, Types.VARCHAR, true, false, null, null,
                List.of());
    }

    private static TableInfo table(SchemaModel model, String name) {
        return model.tables().stream()
                .filter(table -> table.name().equals(name))
                .findFirst()
                .orElseThrow(() -> new AssertionError("missing table " + name));
    }

    private static SchemaModel replaceTable(SchemaModel model, TableInfo replacement) {
        List<TableInfo> tables = new ArrayList<>();
        for (TableInfo table : model.tables()) {
            tables.add(table.name().equals(replacement.name()) ? replacement : table);
        }
        return new SchemaModel(model.databaseProductVersion(), model.schemaName(), tables,
                model.foreignKeys());
    }
}
