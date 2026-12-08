package com.schematomcp.plan;

import com.schematomcp.model.ColumnInfo;
import com.schematomcp.model.ForeignKeyInfo;
import com.schematomcp.model.IndexInfo;
import com.schematomcp.model.SchemaModel;
import com.schematomcp.model.TableInfo;
import com.schematomcp.model.UniqueConstraintInfo;
import java.sql.Types;
import java.util.List;

/**
 * Hand-built {@link SchemaModel} mirroring what {@code SchemaIntrospector} returns for
 * {@code sample-db/shop.sql}.
 *
 * <p>The fixture is deliberately independent of any database so planner tests stay fast and
 * deterministic. Tables are sorted by name, foreign keys and indexes by their names, matching
 * the introspector's ordering.</p>
 */
public final class ShopFixture {

    private ShopFixture() {
    }

    /**
     * Builds the shop schema model.
     *
     * @return the four-table sample schema with keys, constraints and indexes
     */
    public static SchemaModel model() {
        return new SchemaModel("16.2", "public",
                List.of(customers(), orderItems(), orders(), products()),
                List.of(
                        new ForeignKeyInfo("order_items_order_id_fkey", "order_items",
                                List.of("order_id"), "orders", List.of("id")),
                        new ForeignKeyInfo("order_items_product_id_fkey", "order_items",
                                List.of("product_id"), "products", List.of("id")),
                        new ForeignKeyInfo("orders_customer_id_fkey", "orders",
                                List.of("customer_id"), "customers", List.of("id"))));
    }

    private static TableInfo customers() {
        return new TableInfo("customers", "People who place orders in the shop.",
                List.of(
                        new ColumnInfo("id", 1, "int8", Types.BIGINT, false, true, null, null,
                                List.of()),
                        new ColumnInfo("name", 2, "varchar", Types.VARCHAR, false, false, 120,
                                null, List.of()),
                        new ColumnInfo("email", 3, "varchar", Types.VARCHAR, false, false, 200,
                                null, List.of()),
                        new ColumnInfo("country", 4, "varchar", Types.VARCHAR, false, false, 2,
                                null, List.of()),
                        new ColumnInfo("password_hash", 5, "text", Types.VARCHAR, false, false,
                                null, null, List.of()),
                        new ColumnInfo("created_at", 6, "timestamptz",
                                Types.TIMESTAMP_WITH_TIMEZONE, false, true, null, null, List.of())),
                List.of("id"),
                List.of(new UniqueConstraintInfo("customers_email_key", List.of("email"))),
                List.of(
                        new IndexInfo("customers_email_key", List.of("email"), true),
                        new IndexInfo("customers_pkey", List.of("id"), true),
                        new IndexInfo("idx_customers_country", List.of("country"), false)),
                -1);
    }

    private static TableInfo orderItems() {
        return new TableInfo("order_items", null,
                List.of(
                        new ColumnInfo("order_id", 1, "int8", Types.BIGINT, false, false, null,
                                null, List.of()),
                        new ColumnInfo("product_id", 2, "int8", Types.BIGINT, false, false, null,
                                null, List.of()),
                        new ColumnInfo("quantity", 3, "int4", Types.INTEGER, false, false, null,
                                null, List.of()),
                        new ColumnInfo("unit_price", 4, "numeric", Types.NUMERIC, false, false,
                                null, null, List.of())),
                List.of("order_id", "product_id"),
                List.of(),
                List.of(new IndexInfo("order_items_pkey", List.of("order_id", "product_id"),
                        true)),
                -1);
    }

    private static TableInfo orders() {
        return new TableInfo("orders", null,
                List.of(
                        new ColumnInfo("id", 1, "int8", Types.BIGINT, false, true, null, null,
                                List.of()),
                        new ColumnInfo("customer_id", 2, "int8", Types.BIGINT, false, false, null,
                                null, List.of()),
                        new ColumnInfo("amount", 3, "numeric", Types.NUMERIC, false, false, null,
                                null, List.of()),
                        new ColumnInfo("status", 4, "order_status", Types.VARCHAR, false, true,
                                null, null,
                                List.of("pending", "paid", "shipped", "cancelled")),
                        new ColumnInfo("placed_at", 5, "timestamptz",
                                Types.TIMESTAMP_WITH_TIMEZONE, false, true, null, null, List.of())),
                List.of("id"),
                List.of(),
                List.of(
                        new IndexInfo("idx_orders_customer", List.of("customer_id"), false),
                        new IndexInfo("orders_pkey", List.of("id"), true)),
                -1);
    }

    private static TableInfo products() {
        return new TableInfo("products", null,
                List.of(
                        new ColumnInfo("id", 1, "int8", Types.BIGINT, false, true, null, null,
                                List.of()),
                        new ColumnInfo("sku", 2, "varchar", Types.VARCHAR, false, false, 40, null,
                                List.of()),
                        new ColumnInfo("name", 3, "varchar", Types.VARCHAR, false, false, 200,
                                null, List.of()),
                        new ColumnInfo("price", 4, "numeric", Types.NUMERIC, false, false, null,
                                null, List.of()),
                        new ColumnInfo("active", 5, "bool", Types.BIT, false, true, null, null,
                                List.of()),
                        new ColumnInfo("attributes", 6, "jsonb", Types.OTHER, true, false, null,
                                null, List.of())),
                List.of("id"),
                List.of(new UniqueConstraintInfo("products_sku_key", List.of("sku"))),
                List.of(
                        new IndexInfo("products_pkey", List.of("id"), true),
                        new IndexInfo("products_sku_key", List.of("sku"), true)),
                -1);
    }
}
