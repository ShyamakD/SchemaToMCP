package com.schematomcp.model;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.Types;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class ModelJsonTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static <T> void assertRoundTrip(Object value, Class<T> type) throws Exception {
        String json = MAPPER.writeValueAsString(value);
        T restored = MAPPER.readValue(json, type);
        assertThat(restored).isEqualTo(value);
    }

    private static ColumnInfo statusColumn() {
        return new ColumnInfo("status", 2, "order_status", Types.VARCHAR, false, true, 20,
                "Order status", List.of("pending", "paid"));
    }

    private static TableInfo customersTable() {
        ColumnInfo id = new ColumnInfo("id", 1, "int8", Types.BIGINT, false, true, null,
                "primary key", List.of());
        return new TableInfo("customers", "People who place orders.", List.of(id, statusColumn()),
                List.of("id"), List.of(new UniqueConstraintInfo("customers_email_key", List.of("email"))),
                List.of(new IndexInfo("idx_customers_country", List.of("country"), false)), 42L);
    }

    private static ForeignKeyInfo customerForeignKey() {
        return new ForeignKeyInfo("orders_customer_id_fkey", "orders", List.of("customer_id"),
                "customers", List.of("id"));
    }

    @Test
    void schemaModelRoundTrips() throws Exception {
        SchemaModel model = new SchemaModel("PostgreSQL 16.1", "public", List.of(customersTable()),
                List.of(customerForeignKey()));

        assertRoundTrip(model, SchemaModel.class);
    }

    @Test
    void tableInfoRoundTrips() throws Exception {
        assertRoundTrip(customersTable(), TableInfo.class);
    }

    @Test
    void columnInfoRoundTrips() throws Exception {
        assertRoundTrip(statusColumn(), ColumnInfo.class);
    }

    @Test
    void foreignKeyInfoRoundTrips() throws Exception {
        assertRoundTrip(customerForeignKey(), ForeignKeyInfo.class);
    }

    @Test
    void uniqueConstraintInfoRoundTrips() throws Exception {
        assertRoundTrip(new UniqueConstraintInfo("uq", List.of("a", "b")), UniqueConstraintInfo.class);
    }

    @Test
    void indexInfoRoundTrips() throws Exception {
        assertRoundTrip(new IndexInfo("idx", List.of("a", "b"), true), IndexInfo.class);
    }

    @Test
    void resolvedTypeRoundTrips() throws Exception {
        assertRoundTrip(new ResolvedType("Long", "integer", "", "setLong", true), ResolvedType.class);
    }

    @Test
    void nullListsBecomeEmpty() {
        SchemaModel model = new SchemaModel(null, "public", null, null);
        assertThat(model.tables()).isEmpty();
        assertThat(model.foreignKeys()).isEmpty();

        TableInfo table = new TableInfo("t", null, null, null, null, null, -1L);
        assertThat(table.columns()).isEmpty();
        assertThat(table.primaryKey()).isEmpty();
        assertThat(table.uniqueConstraints()).isEmpty();
        assertThat(table.indexes()).isEmpty();

        ColumnInfo column = new ColumnInfo("c", 1, "text", Types.VARCHAR, true, false, null, null, null);
        assertThat(column.enumValues()).isEmpty();

        assertThat(new ForeignKeyInfo("fk", "a", null, "b", null).fromColumns()).isEmpty();
        assertThat(new ForeignKeyInfo("fk", "a", null, "b", null).toColumns()).isEmpty();
        assertThat(new UniqueConstraintInfo("uq", null).columns()).isEmpty();
        assertThat(new IndexInfo("idx", null, false).columns()).isEmpty();
    }

    @Test
    void listsAreDefensivelyCopied() {
        List<String> columns = new ArrayList<>(List.of("a"));
        UniqueConstraintInfo constraint = new UniqueConstraintInfo("uq", columns);

        columns.add("b");

        assertThat(constraint.columns()).containsExactly("a");
    }
}
