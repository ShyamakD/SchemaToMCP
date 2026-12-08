package com.schematomcp.core;

import static org.assertj.core.api.Assertions.assertThat;

import com.schematomcp.model.ColumnInfo;
import com.schematomcp.model.ParamDef;
import com.schematomcp.model.ResolvedType;
import com.schematomcp.model.SchemaModel;
import com.schematomcp.model.TableInfo;
import com.schematomcp.model.ToolDef;
import com.schematomcp.model.ToolKind;
import com.schematomcp.model.ToolPlan;
import com.schematomcp.plan.Selection;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Types;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PlanFileTest {

    @TempDir
    Path tempDir;

    private static ColumnInfo column(String name, String pgType) {
        return new ColumnInfo(name, 1, pgType, Types.VARCHAR, true, false, null, null, List.of());
    }

    private static SchemaModel model() {
        TableInfo customers = new TableInfo("customers", null,
                List.of(column("id", "int8"), column("email", "varchar"), column("password_hash", "text")),
                List.of("id"), List.of(), List.of(), -1L);
        TableInfo orders = new TableInfo("orders", null,
                List.of(column("id", "int8"), column("customer_id", "int8")),
                List.of("id"), List.of(), List.of(), -1L);
        return new SchemaModel("PostgreSQL 16", "public", List.of(customers, orders), List.of());
    }

    private static ToolPlan plan() {
        ResolvedType idType = new ResolvedType("Long", "integer", "", "setLong", true);
        ResolvedType intType = new ResolvedType("Integer", "integer", "", "setInt", true);
        List<ParamDef> params = List.of(
                new ParamDef("id", "id", idType, true, "Id of the customer.", null, null, null),
                new ParamDef("limit", null, intType, false, "Maximum rows.", 1, 100, 25),
                new ParamDef("offset", null, intType, false, "Rows to skip.", 0, 100000, 0));
        ToolDef tool = new ToolDef("get_customer_by_id", "Get customer", "Get one customer by id.",
                ToolKind.GET_BY_PK, "customers", null, params, List.of("id", "email"),
                "SELECT \"id\", \"email\"\nFROM \"public\".\"customers\"\nWHERE \"id\" = ?", true, true);
        return new ToolPlan("shop-mcp", "com.example.shopmcp", List.of(tool), List.of("A warning."));
    }

    private static PlanFile planFile(String jdbcUrl) {
        return new PlanFile("1.0", jdbcUrl, "shop", "public", Selection.defaults(model()), plan(),
                new OutputOptions("/tmp/out", "shop-mcp", "com.example.shopmcp", "com.example", true));
    }

    @Test
    void roundTripsCleanPlan() throws Exception {
        Path file = tempDir.resolve("plan.json");
        PlanFile original = planFile("jdbc:postgresql://localhost:5432/shop?sslmode=disable");

        PlanFile.save(file, original);
        PlanFile loaded = PlanFile.load(file);

        assertThat(loaded).isEqualTo(original);
    }

    @Test
    void neverWritesPasswords() throws Exception {
        Path file = tempDir.resolve("plan.json");
        String secretUrl = "jdbc:postgresql://u:secret@h/db?password=secret&sslmode=disable";

        PlanFile.save(file, planFile(secretUrl));

        String text = Files.readString(file);
        assertThat(text).doesNotContain("secret");
        assertThat(text).doesNotContain("password=secret");
        assertThat(text).doesNotContain("u:secret@");
        assertThat(text).contains("jdbc:postgresql://h/db?sslmode=disable");
        assertThat(PlanFile.load(file).jdbcUrl()).isEqualTo("jdbc:postgresql://h/db?sslmode=disable");
    }

    @Test
    void writesDeterministicJson() throws Exception {
        Path first = tempDir.resolve("first.json");
        Path second = tempDir.resolve("second.json");
        PlanFile original = planFile("jdbc:postgresql://localhost:5432/shop?sslmode=disable");

        PlanFile.save(first, original);
        PlanFile.save(second, original);

        assertThat(Files.readString(first)).isEqualTo(Files.readString(second));
    }

    @Test
    void createsMissingParentDirectories() throws Exception {
        Path file = tempDir.resolve("nested/deeper/plan.json");

        PlanFile.save(file, planFile("jdbc:postgresql://localhost:5432/shop"));

        assertThat(file).exists();
    }
}
