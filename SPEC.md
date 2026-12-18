# SchemaToMCP: Build Specification (Basic Version)

> Audience: developers. Read fully before writing code. Build in the milestone order in section 14. MUST = hard requirement. SHOULD = deviate only with a written reason in the Design Decisions section of `report/SchemaToMCP-Report.pdf`.

## 1. Summary

SchemaToMCP is a Java desktop tool that:
1. Connects to a **PostgreSQL** database over JDBC.
2. **Introspects** its schema (tables, columns, PKs, FKs, unique constraints, indexes).
3. **Plans MCP tools** per selected table/relationship: name, description, input JSON Schema, parameterized read-only SQL.
4. **Generates a standalone Java project**: a working MCP server exposing those tools.
5. **Validates** output (every SQL query checked with `EXPLAIN`, generated sources compiled in-process).
6. Lets the user **test** the generated server from the GUI.

SchemaToMCP is NOT an MCP server. It BUILDS MCP servers. Primary interface: **JavaFX GUI** with five screens: Connect, Schema Map, Tool Map, Generate, Test. A thin CLI exists for scripting/tests. Both share one UI-free engine.

## 2. Grading constraints

University Java course project. These concepts MUST be visible **in the generator itself** (not only generated code):

| Concept | Where in the generator |
|---|---|
| JDBC | `DatabaseMetaData` introspection, `pg_catalog` queries, `EXPLAIN` validation, custom connection pool |
| Multithreading | Custom bounded connection pool; parallel per-table introspection; parallel `EXPLAIN` validation; parallel file rendering; GUI background tasks with progress+cancel; async AI calls |
| Networking | Built-in MCP test client (`java.net.http.HttpClient`) talking to generated server over HTTP; optional AI calls over HTTPS |
| Advanced file I/O | Staging dir, atomic publish with `Files.move(ATOMIC_MOVE)`, rollback on failure/cancel, backup of existing output, SHA-256 manifest, NIO `FileVisitor` cleanup |

Implement each by hand in project code (not hidden in a library). Libraries OK for JSON, logging, tests.

## 3. Scope

### 3.1 In scope (MUST)
- PostgreSQL 14+ only. One schema at a time (default `public`). Base tables only (views listed but disabled).
- Read-only tools only (SELECT).
- User chooses tables and columns to expose. Columns can be **hidden** (never selected/returned).
- Deterministic tool planning (section 9).
- Generated project: Maven, Java 21, MCP over **stdio** and **HTTP** (hand-rolled JSON-RPC 2.0, section 10).
- Validation: parallel `EXPLAIN`, in-process compile.
- Atomic, cancellable, rollback-safe file output.
- JavaFX GUI with all five screens. CLI with flags.
- Save/load plan file `.schematomcp/plan.json`.
- Optional AI step: improve tool descriptions only (section 13). Everything works with AI off.

### 3.2 Out of scope (MUST NOT build)
Other databases; write tools; views/functions/procedures; NL custom tools; regenerating while preserving user edits (basic version backs up and replaces); auth on generated HTTP server (bind 127.0.0.1, document limitation); interactive prompt CLI; MCP resources, prompts, sampling, subscriptions, SSE.

### 3.3 Non-functional
- GUI thread MUST never block on I/O (>~50 ms work goes to background threads).
- Credentials MUST never be written to generated sources, logs or plan file. Passwords in memory only (`char[]`, cleared after use where practical).
- Startup to Connect screen < 3 s. 50-table schema: Generate to done < 30 s (excluding AI).

## 4. Tech stack

| Item | Choice |
|---|---|
| JDK | 21 LTS (records, sealed, pattern matching, virtual threads, text blocks) |
| Build | Maven 3.9+, single module |
| GUI | OpenJFX 21.x (`javafx-controls`, `javafx-web`), `org.openjfx:javafx-maven-plugin` for `mvn javafx:run` |
| JDBC | `org.postgresql:postgresql` 42.7.x |
| JSON | `jackson-databind` 2.17+ |
| Logging | `slf4j-api` + `slf4j-simple` (generator) |
| Diagrams | mermaid.js 11.x vendored in resources, rendered in JavaFX `WebView`; MUST work offline |
| Tests | JUnit 5, AssertJ, Testcontainers (`postgresql`) |
| Generated server pool | HikariCP 5.x/6.x (generated project only; generator also declares it for the compile classpath). Generator uses its OWN custom pool |

No official MCP Java SDK in the generated server (hand-roll the small protocol subset). No other runtime deps without a reason in the Design Decisions section of `report/SchemaToMCP-Report.pdf`.

## 5. Architecture

```
GUI (5 screens) / CLI  --calls-->  ENGINE (no UI code)
                                   ConnectionConfig -> SimpleConnectionPool
                                   SchemaIntrospector -> SchemaModel
                                   TypeResolver
                                   ToolPlanner -> ToolPlan (+ QueryBuilder)
                                   [DescriptionEnhancer] (optional)
                                   QueryValidator (parallel EXPLAIN)
                                   CodeGenerator (templates -> RenderedFile)
                                   CompileChecker (javax.tools)
                                   AtomicPublisher (staging -> target)
                                   McpTestClient (HttpClient)
          <-- ProgressListener events
```

### 5.1 Pipeline
`GenerationPipeline.run(GenerationRequest, ProgressListener, CancellationToken)`:

| # | Stage | Input | Output | Concurrency |
|---|---|---|---|---|
| 1 | INTROSPECT | ConnectionConfig, schema | SchemaModel | parallel per table |
| 2 | PLAN | SchemaModel, Selection | ToolPlan | single thread |
| 3 | ENHANCE (optional) | ToolPlan | ToolPlan w/ better descriptions | async parallel HTTP |
| 4 | VALIDATE | ToolPlan | ValidationReport | parallel EXPLAIN over pool |
| 5 | RENDER | ToolPlan, OutputOptions | List<RenderedFile> in staging | parallel per file |
| 6 | COMPILE | staging dir | CompileReport | single task |
| 7 | PUBLISH | staging, target | final output | single thread, atomic |

GUI runs 1,2 earlier (Connect->Schema Map->Tool Map); Generate screen runs 3-7. Pipeline MUST support running stages individually and whole.

### 5.2 Progress and cancellation
```java
public interface ProgressListener {
    void stageStarted(Stage stage, int totalUnits);
    void unitCompleted(Stage stage, String unitName);
    void log(LogLevel level, String message);
    void stageFinished(Stage stage, StageResult result); // SUCCESS, FAILED, CANCELLED, SKIPPED
}
```
- Engine calls listener from worker threads. GUI adapter wraps in `Platform.runLater`. Engine MUST NOT import `javafx.*`.
- `CancellationToken` wraps an `AtomicBoolean`. Workers check between units. Cancel also `Future.cancel(true)` in-flight tasks and `Statement.cancel()` running queries.
- On cancel/failure in stages 5-7: staging dir MUST be deleted and target left exactly as before.

## 6. Repository layout

```
schema-to-mcp/  (project root = this folder)
├── pom.xml, README.md, SPEC.md
├── report/SchemaToMCP-Report.pdf
├── sample-db/shop.sql
└── src/main/java/com/schematomcp/
    ├── Launcher.java              # main(); does NOT extend Application
    ├── app/ CliMain.java, GuiMain.java
    ├── core/ GenerationPipeline, GenerationRequest, Stage, ProgressListener, CancellationToken, PlanFile, (LogLevel, StageResult)
    ├── db/ ConnectionConfig, SimpleConnectionPool, PooledConnection, SchemaIntrospector
    ├── model/                     # immutable records (section 7)
    ├── types/ TypeResolver
    ├── plan/ ToolPlanner, NamingStrategy, QueryBuilder, Selection
    ├── ai/ AiClient, OpenAiCompatibleClient, DescriptionEnhancer
    ├── validate/ QueryValidator, CompileChecker
    ├── codegen/ CodeGenerator, Template, JavaNames, RenderedFile
    ├── io/ AtomicPublisher, Manifest, DeleteTreeVisitor
    ├── testclient/ ServerProcess, McpTestClient
    └── gui/ MainWindow, FxProgressAdapter, screens/{Connect,SchemaMap,ToolMap,Generate,Test}Screen,
             diagram/{MermaidView, ErDiagramBuilder, ToolDiagramBuilder}
src/main/resources/ templates/*.tmpl, web/{mermaid.min.js,diagram.html}, css/app.css
src/test/java/com/schematomcp/...
```
Dependency rule: engine packages MUST NOT depend on `gui` or `app`. Add a test that scans imports: no `javafx` imports outside `gui` and `app/GuiMain`.

## 7. Data models
All Java **records**, immutable (`List.copyOf`), Jackson-serializable, package `com.schematomcp.model` unless noted.

### 7.1 Schema model
```java
public record SchemaModel(String databaseProductVersion, String schemaName, List<TableInfo> tables, List<ForeignKeyInfo> foreignKeys) {}
public record TableInfo(String name, String comment, List<ColumnInfo> columns, List<String> primaryKey,
    List<UniqueConstraintInfo> uniqueConstraints, List<IndexInfo> indexes, long estimatedRows) {}
public record ColumnInfo(String name, int ordinal, String pgType, int jdbcType, boolean nullable, boolean hasDefault,
    Integer maxLength, String comment, List<String> enumValues) {}
public record ForeignKeyInfo(String name, String fromTable, List<String> fromColumns, String toTable, List<String> toColumns) {}
public record UniqueConstraintInfo(String name, List<String> columns) {}
public record IndexInfo(String name, List<String> columns, boolean unique) {}
```
(comment may be null; primaryKey empty if none; estimatedRows -1 if unknown; pgType e.g. "int4","varchar","timestamptz","_text","my_enum"; enumValues non-empty only for enum types.)

### 7.2 Type mapping
```java
public record ResolvedType(String javaType, String jsonSchemaType, String jsonFormat, String jdbcSetter, boolean filterable) {}
```
`TypeResolver.resolve(ColumnInfo)` MUST implement:

| Postgres type(s) | Java | JSON Schema | format | filterable |
|---|---|---|---|---|
| int2, int4, serial | Integer | integer | | yes |
| int8, bigserial | Long | integer | | yes |
| numeric, decimal | java.math.BigDecimal | number (output as string) | | yes |
| float4, float8 | Double | number | | yes |
| bool | Boolean | boolean | | yes |
| text, varchar, bpchar, citext | String | string (+maxLength) | | yes |
| uuid | java.util.UUID | string | uuid | yes |
| date | java.time.LocalDate | string | date | yes |
| timestamp | java.time.LocalDateTime | string | date-time | yes |
| timestamptz | java.time.OffsetDateTime | string | date-time | yes |
| time, timetz | String | string | time | no |
| enum types | String | string + enum:[...] | | yes |
| json, jsonb | String (raw JSON) | object (output only) | | no |
| arrays (_int4, _text...) | java.util.List<...> | array (output only) | | no |
| bytea | excluded by default | | | no |
| anything else | String | string | | no (log warning) |

Generated code MUST parse incoming JSON values into the Java type before binding (`UUID.fromString`, `OffsetDateTime.parse`, ...).

### 7.3 Selection
```java
public record Selection(String schemaName, Map<String, TableSelection> tables) {}
public record TableSelection(boolean exposed, Set<String> hiddenColumns, Set<String> extraFilterColumns) {}
```
Defaults: every table exposed; columns matching `(?i).*(password|passwd|secret|token|api_key|ssn|salt|hash).*` hidden by default (warning badge in GUI).

### 7.4 Tool plan
```java
public record ToolPlan(String serverName, String javaPackage, List<ToolDef> tools, List<String> warnings) {}
public record ToolDef(String name /* ^[a-z][a-z0-9_]{0,63}$ */, String title, String description, ToolKind kind,
    String table, String relatedTable, List<ParamDef> params, List<String> outputColumns, String sql,
    boolean returnsSingleRow, boolean enabled) {}
// ToolKind: GET_BY_PK, GET_BY_UNIQUE, LIST, LIST_BY_FK, LIST_BY_COLUMN
public record ParamDef(String name, String column /* null for limit/offset */, ResolvedType type, boolean required,
    String description, Integer minimum, Integer maximum, Integer defaultValue) {}
```
params are in SQL placeholder order, then limit/offset.

### 7.5 Reports
```java
public record ValidationReport(List<QueryCheck> checks) { boolean allPassed() {...} }
public record QueryCheck(String toolName, boolean ok, String error, Duration elapsed) {}
public record CompileReport(boolean ok, List<String> diagnostics) {}
public record RenderedFile(Path relativePath, String content) {}
```

### 7.6 Plan file
`.schematomcp/plan.json`: spec version, connection URL WITHOUT password, username, schema, `Selection`, `ToolPlan` (incl. user edits), output options. MUST NOT store password or AI key. Loading re-introspects and reports missing tables/columns.

## 8. Pipeline stages in detail

### 8.1 Connection and custom pool (`db`)
`ConnectionConfig`: host, port, database, user, password (`char[]`), sslMode, schema. URL `jdbc:postgresql://host:port/db?sslmode=...&ApplicationName=SchemaToMCP`. Also accepts a full pasted JDBC URL. `toString()` masks the password.

`SimpleConnectionPool` MUST be hand-written:
- Fixed max size (default `min(8, availableProcessors*2)`), lazily creates connections.
- Idle in an `ArrayBlockingQueue<Connection>`; a `Semaphore` (or capacity) bounds total.
- `borrow(Duration timeout)` returns `PooledConnection` (AutoCloseable; `close()` returns to pool, rolling back any open transaction).
- Each connection: `setReadOnly(true)`, `setAutoCommit(false)`, `SET statement_timeout = '5s'`.
- Validates with `isValid(1)` before handout; replaces broken ones.
- `shutdown()` closes all; borrow after shutdown throws `IllegalStateException`.
- A Connection is never shared by two threads simultaneously.
- Unit tests MUST cover: more concurrent borrowers than pool size (wait, nobody gets same connection), timeout, shutdown, broken connection replacement. Use a connection-supplier abstraction so tests can use fakes.

### 8.2 Introspection
1. Borrow one connection; read `getDatabaseProductVersion()`; list schemas excluding `pg_catalog`, `information_schema`, `pg_toast*`.
2. List tables via `getTables(null, schema, "%", new String[]{"TABLE"})`.
3. Submit **one task per table** to an `ExecutorService` (sized to pool). Each borrows its own connection and reads `getColumns`, `getPrimaryKeys`, `getImportedKeys`, `getIndexInfo`, plus pg_catalog extras: enum labels (`pg_enum`), comments (`col_description`, `obj_description`), unique constraints (`pg_constraint contype='u'`), `pg_class.reltuples`, real type name (`pg_type.typname`/`format_type`).
4. `unitCompleted(INTROSPECT, tableName)` after each.
5. Collect, sort tables by name, build `SchemaModel`. Group composite FKs by FK_NAME and KEY_SEQ.
6. If one table fails, stage fails naming the table; partial results discarded.

### 8.3 Planning
Pure function `ToolPlan plan(SchemaModel, Selection, PlannerOptions)`. No I/O. Rules in section 9.

### 8.4 Enhance (optional) - section 13. Disabled/no key => SKIPPED.

### 8.5 Validation
- Per enabled tool, a task borrows a pooled connection and runs `EXPLAIN (FORMAT JSON) <sql>` as prepared statement with **typed dummy values** (0 numbers, "" strings, epoch dates, zero UUID, first enum label).
- Read-only transaction; always rolled back.
- `unitCompleted(VALIDATE, toolName)`. Any failure fails the stage listing every failing tool + Postgres message.
- Parallel (bounded by pool). Log total wall time and sum of per-query times (speedup visible in demo).

### 8.6 Rendering
- Staging dir as sibling of target: `<targetParent>/.<targetName>.staging-<uuid>/` (same filesystem for ATOMIC_MOVE).
- Render and write files in parallel (one task per file) with `Files.writeString(..., CREATE_NEW, WRITE)` UTF-8.
- Templates in `src/main/resources/templates/`. `Template` supports only `{{name}}`, `{{#list}}...{{/list}}` loops and `{{^flag}}...{{/flag}}` negation. < ~150 lines. Values inserted raw; callers escape Java string literals with `JavaNames.javaStringLiteral(...)`.
- Write `.schematomcp/manifest.json`: each file's relative path, size, SHA-256 (computed with `MessageDigest` while writing).

### 8.7 Compile check
- `ToolProvider.getSystemJavaCompiler()`; null => SKIPPED with warning.
- Compile all `.java` under staging `src/main/java` into temp `target/classes` in staging, using the generator's own runtime classpath (`java.class.path`). Generator pom MUST declare HikariCP.
- Any error fails the stage; diagnostics to GUI log.
- Compiled classes kept for Test screen but excluded from published output (delete before publish; document the choice).

### 8.8 Publish
1. Target absent: `Files.move(staging, target, ATOMIC_MOVE)`; on `AtomicMoveNotSupportedException` fall back to recursive copy + delete staging, log warning.
2. Target exists and non-empty: require explicit overwrite (GUI checkbox / `--overwrite`). Rename existing to `<target>.bak-<yyyyMMdd-HHmmss>` (atomic), then move staging in. If second move fails, move backup back.
3. Any exception/cancel before 1 or 2 completes: delete staging via `Files.walkFileTree` + `DeleteTreeVisitor`.
4. JVM shutdown hook deletes leftover staging dirs created by this process.
5. On startup, list stale `.*.staging-*` siblings in last used output parent and offer to delete.

### 8.9 Test client
- `ServerProcess`: `ProcessBuilder` runs `java -cp <classes>:<generator classpath> <pkg>.McpServer --http --port <free port>` with env `DB_URL`, `DB_USER`, `DB_PASSWORD`. Streams stdout/stderr to GUI log on a background thread.
- Free port via `ServerSocket(0)`. Wait for `GET /health` 200 (poll 200 ms, timeout 15 s).
- `McpTestClient`: `java.net.http.HttpClient` (`sendAsync`) POST JSON-RPC to `/mcp`: `initialize`, `notifications/initialized`, `tools/list`, `tools/call`.
- Stop: `destroy()`, then `destroyForcibly()` after 3 s.

## 9. Tool planning rules
Deterministic: same input => identical `ToolPlan`. Order: table name, then kind (order below), then column name.

### 9.1 Naming
- Table -> entity: snake_case singular. Singularize: `ies -> y`, `sses -> ss`, `xes|ches|shes -> drop "es"`, trailing `s` (not `ss`) dropped; else unchanged. `customers->customer`, `categories->category`, `order_items->order_item`, `addresses->address`, `status->status`.
- Plural for list tools: raw table name if it ends in `s`, else `<entity>s`.
- Tool names: lowercase snake_case matching `^[a-z][a-z0-9_]{0,63}$`. Truncate long names + 4-char hash for uniqueness.
- Collision: append `_2`, `_3`, add a planner warning.
- Java class names: PascalCase(entity)+`Tools` (`OrderItemTools`). Reserved words / leading digit get `_` / `T` prefix.
- SQL identifiers ALWAYS double-quoted, internal quotes doubled. Never interpolate values into SQL.

### 9.2 Tool kinds
For each exposed table T (entity e, plural p), visible columns V = columns minus hidden:

| Kind | Condition | Name | Params | SQL | Returns |
|---|---|---|---|---|---|
| GET_BY_PK | T has PK and no PK col hidden | `get_<e>_by_<pkcols joined _and_>` | each PK col, required | `SELECT <V> FROM "s"."T" WHERE "pk1" = ? [AND ...]` | single row |
| GET_BY_UNIQUE | each single-column unique constraint/unique index on visible filterable col, not the PK | `get_<e>_by_<col>` | that col, required | `... WHERE "col" = ?` | single row |
| LIST | always | `list_<p>` | limit, offset | `SELECT <V> FROM "s"."T" ORDER BY <pk or first col> LIMIT ? OFFSET ?` | rows |
| LIST_BY_FK | each FK from T to another exposed table, all FK cols visible | `list_<p>_by_<fkcols joined _and_>` | FK cols (required), limit, offset | `... WHERE "fk1" = ? [AND ...] ORDER BY ... LIMIT ? OFFSET ?` | rows |
| LIST_BY_COLUMN | visible, filterable, not PK, not unique, not already an FK filter, AND (leading column of a non-unique index OR enum/boolean OR in `extraFilterColumns`) | `list_<p>_by_<col>` | that col (required), limit, offset | `... WHERE "col" = ? ORDER BY ... LIMIT ? OFFSET ?` | rows |

Notes:
- Unindexed text/varchar columns are NOT auto-filtered (user can add manually).
- `limit`: integer, default 25, min 1, max 100. `offset`: integer, default 0, min 0, max 100000. Both optional.
- ORDER BY = PK columns, or first visible column if no PK.
- Tables without PK still get LIST etc. plus a planner warning.
- Tool budget: if >60 enabled tools, add a warning (GUI banner). Do not auto-cut.

### 9.3 Default descriptions
- GET_BY_PK: "Get one <entity words> by its <pk words>. Returns all exposed columns: <c1>, <c2>, .... Returns an error if no row matches." Append table comment if present.
- LIST: "List <plural words> with pagination (limit default 25, max 100). Ordered by <order cols>."
- LIST_BY_FK: "List <plural words> that belong to a given <parent entity words>, filtered by <fk col>. Use get_<parent>_by_id first if you only have other details."
- LIST_BY_COLUMN: "List <plural words> where <col words> equals the given value." For enums append "Allowed values: a, b, c."
- Param descriptions: column comment if present, else "<Column words> of the <entity words>."

### 9.4 Worked example
`customers(id PK, name, email UNIQUE, country INDEXED)`, `orders(id PK, customer_id FK->customers.id, amount, status ENUM)` yield:
```
get_customer_by_id(id)
get_customer_by_email(email)
list_customers(limit?, offset?)
list_customers_by_country(country, limit?, offset?)
get_order_by_id(id)
list_orders(limit?, offset?)
list_orders_by_customer_id(customer_id, limit?, offset?)
list_orders_by_status(status, limit?, offset?)
```
SQL for `list_orders_by_customer_id`:
```sql
SELECT "id", "customer_id", "amount", "status"
FROM "public"."orders"
WHERE "customer_id" = ?
ORDER BY "id"
LIMIT ? OFFSET ?
```

## 10. Generated MCP server

### 10.1 Layout (`<pkgPath>` e.g. `shopmcp`)
```
<output-dir>/
├── pom.xml, README.md, .env.example, .gitignore
├── .schematomcp/plan.json, schema.json, manifest.json
└── src/main/java/<pkgPath>/
    ├── McpServer.java            # main(): --stdio (default) | --http --port N --host H
    ├── protocol/ JsonRpc.java, McpDispatcher.java
    ├── transport/ StdioTransport.java, HttpTransport.java, ServerLimits.java (auth token, body/concurrency limits)
    ├── db/ Database.java         # HikariCP from env vars, read-only
    ├── core/ Tool.java (interface: name(), definition() JSON, call(JsonNode args)),
    │         ToolSupport.java (row->JSON, arg parsing, limit/offset clamp)
    └── tools/ ToolRegistry.java,
               <Entity>Tools.java (one class per table, one inner Tool per ToolDef)
```

### 10.2 Generated pom.xml
groupId/artifactId from options (default `com.example` / `<serverName>`), Java 21. Deps: postgresql, HikariCP, jackson-databind, slf4j-simple. `maven-shade-plugin` fat jar with `Main-Class` = `<pkg>.McpServer`. `mvn -q package` then `java -jar target/<artifactId>.jar` MUST work with only env vars.

### 10.3 Config (env vars; optionally local `.env` simple KEY=VALUE)
`DB_URL` (req), `DB_USER` (req), `DB_PASSWORD` (req), `DB_POOL_SIZE` (5), `DB_STATEMENT_TIMEOUT_MS` (5000), `MCP_HTTP_HOST` (`127.0.0.1`), `MCP_HTTP_PORT` (8080), `MCP_AUTH_TOKEN` (unset/blank = no auth), `MCP_MAX_BODY_BYTES` (1048576), `MCP_MAX_CONCURRENT` (32; invalid/non-positive numeric values fall back to defaults). Hikari: `readOnly=true`, `connectionInitSql = SET statement_timeout = <ms>`.

### 10.4 Protocol
JSON-RPC 2.0, MCP subset. Target version **`2025-11-25`**. Server MUST also work when a client skips `initialize` (answer `tools/list`/`tools/call` regardless).

| Method | Behavior |
|---|---|
| initialize | `{protocolVersion: <client's if 2025-06-18, 2025-11-25 or 2026-07-28, else "2025-11-25">, capabilities:{tools:{listChanged:false}}, serverInfo:{name,version}, instructions:"<short text listing tables>"}` |
| notifications/initialized | no response |
| ping | `{}` |
| tools/list | `{tools:[...]}` each: `name,title,description,inputSchema` (type object, properties, required, additionalProperties:false), `annotations:{readOnlyHint:true,idempotentHint:true,openWorldHint:false}` |
| tools/call | validate args (required present, types parse, limit/offset clamped); run SQL; reply `{content:[{type:"text",text:<JSON string>}], structuredContent:<result>, isError:false}` |
| unknown | error `-32601` |

Result shapes:
- Single-row: `{"row":{...}}`; no match => tool result `isError:true` text `"No <entity> found with <param>=<value>"`.
- List: `{"rows":[...],"count":n,"limit":l,"offset":o,"hasMore":bool}`; fetch limit+1 for hasMore, return limit.
- numeric as strings; timestamps ISO-8601; jsonb parsed JSON; arrays JSON arrays; nulls null.

Errors: invalid params `-32602`; SQL errors/timeouts => tool result `isError:true` with safe message (no stack traces/connection strings); malformed JSON `-32700`; invalid request `-32600`.

### 10.5 Transports
**Stdio (default):** UTF-8 lines from `System.in`, one JSON-RPC message per line; responses single lines to `System.out`, flushed. NOTHING else on stdout; logs to stderr. Each request on a virtual thread; writes serialized with a lock.

**HTTP (`--http`):** `com.sun.net.httpserver.HttpServer` on `MCP_HTTP_HOST:MCP_HTTP_PORT`, virtual-thread executor.
- `POST /mcp`: one JSON-RPC message; `Content-Type: application/json`; notifications => `202` empty. Support `MCP-Protocol-Version` header (accept listed versions, else 400).
- `GET /mcp` => 405. `GET /health` => `200 {"status":"ok"}` after DB check.
- `Origin` header present and not `http://localhost*`/`http://127.0.0.1*` => 403.
- No session ids.
- Check order on `/mcp`: method (405) -> bearer auth -> origin -> protocol version -> concurrency permit -> body size -> dispatch.
- `MCP_AUTH_TOKEN` set requires `Authorization: Bearer <token>` (SHA-256 digests compared with `MessageDigest.isEqual`); missing/wrong token => 401, `WWW-Authenticate: Bearer`, JSON-RPC `-32001`. `/health` is unauthenticated. HTTP mode on a non-loopback host (`127.0.0.1`, `localhost`, `::1`, `[::1]`) with no token exits 2 before opening a port.
- `MCP_MAX_BODY_BYTES` (default 1 MiB): bodies with a larger `Content-Length` are rejected with 413 immediately; otherwise read at most limit+1 bytes and reject with 413 (`-32600`, "Request too large") if exceeded. Exactly the limit is accepted. Stdio discards overlong lines unbuffered and writes one `-32600` error line, then continues.
- `MCP_MAX_CONCURRENT` (default 32): non-blocking semaphore; exhausted permits => 503 with `Retry-After: 1` and JSON-RPC `-32002`. Permits are always released.

### 10.6 Generated README
Tools table, build/run commands, env vars, example stdio client config JSON (`{"command":"java","args":["-jar","/abs/path/target/<artifact>.jar"],"env":{...}}`), MCP Inspector test (`npx @modelcontextprotocol/inspector`), security notes (read-only DB role, example `CREATE ROLE ...; GRANT SELECT ...`), footer "Generated by SchemaToMCP on <date>".

### 10.7 Code quality
Compiles with `-Xlint:all` without errors. Readable, Javadoc on each tool class, no dead code. One `PreparedStatement` per call, try-with-resources.

## 11. GUI specification

### 11.1 Shell
`MainWindow`: single Stage, min 1100x720. Top: step bar (5 steps, current highlighted, completed clickable). Center: screen. Bottom: Back/Next + status line. Next disabled until screen valid. Menu: File > Open plan, Save plan, Exit; Help > About. Long work in `javafx.concurrent.Task`/`Service` on an app-wide `ExecutorService`; progress bars bound to task progress; controls disabled while running. Errors: inline red banner + details expander. Light theme in `css/app.css`.

### 11.2 Connect
Fields: Host, Port (5432), Database, Username, Password (`PasswordField`), SSL mode (disable/prefer/require), or toggle to paste full JDBC URL.
- **Test connection** (background): success => green card with server version, current user, and whether user has write privileges (`has_table_privilege`; if INSERT/UPDATE/DELETE exists, amber warning recommending a read-only role).
- **Schema** dropdown populated after successful test.
- "Remember connection (without password)" via `java.util.prefs.Preferences`.
- Next: runs INTROSPECT with progress ("Reading table 7 of 23: orders") then goes to Schema Map.

### 11.3 Schema Map
`SplitPane`. Left 30%: `TreeView` with checkboxes (tables -> columns); column badges `PK`,`FK`,`UNIQUE`,`IDX`,`HIDDEN`; unchecking a column hides it; search box; Select all / none. Right 70%: `MermaidView` rendering `erDiagram` from `ErDiagramBuilder` (hidden columns omitted; unexposed tables omitted; FK relationships `||--o{`). Re-render debounced 300 ms. Zoom in/out/fit. Click on entity selects table in tree (JS bridge; SHOULD work, else document and drop). Next: runs PLAN, goes to Tool Map.

Mermaid details: `diagram.html` loads `mermaid.min.js` from same resource folder (`getClass().getResource("/web/diagram.html").toExternalForm()`). Java calls `engine.executeScript("render(" + jsonString(text) + ")")` after load state SUCCEEDED. Sanitize names to `[A-Za-z0-9_]`.

### 11.4 Tool Map
Left: `TableView` of tools (enabled checkbox, name, kind, table, param count), filter by table, banner when >60 enabled. Center: `MermaidView` `flowchart LR`: server node, one node per enabled tool in a `subgraph` per table, edges `server --> tool`, `tool --> table` (cylinder `[(table)]`); LIST_BY_FK also a dotted edge to parent table. Right panel for selected tool: editable name (live validated vs regex + uniqueness), editable description, read-only SQL (monospace), read-only input JSON Schema (pretty), params list. Buttons: "Reset to defaults", "Improve descriptions with AI" (enabled only if AI configured). Output options: folder (`DirectoryChooser`), server name, Java package, groupId, overwrite checkbox. Edits update `ToolPlan` in memory; Save plan writes them.

### 11.5 Generate
Vertical list of stages ENHANCE, VALIDATE, RENDER, COMPILE, PUBLISH: status icon (pending/running/done/failed/skipped/cancelled), own `ProgressBar`, elapsed. Overall bar. Live log (cap 5,000 lines, auto-scroll, level coloring). Buttons: **Generate**, **Cancel**, **Open output folder** (`Desktop.open` on background thread), **Copy README run command**. Success card: tool count, file count, total time, validation time + parallel speedup ("12 queries validated in 180 ms, sequential estimate 1.4 s"), output path. Failure: failing stage red, error + details, and "Output folder was not modified" when rolled back.

### 11.6 Test
**Start server** (compiles if needed, starts generated server in HTTP via `ServerProcess`, shows port + green indicator), **Stop server**. Stdout/stderr panel. Tool picker `ComboBox` from a live `tools/list` call. Dynamic form from `inputSchema` (Spinner for integers, ComboBox for enums, CheckBox for booleans, TextField otherwise; required marked). **Call tool**: sends `tools/call` via `McpTestClient`; raw JSON-RPC request and response side by side, pretty-printed, round-trip time; list results also in a `TableView`. Server process MUST stop when window closes (plus shutdown hook).

## 12. CLI
`java -jar schema-to-mcp.jar` with no args launches GUI. `--cli` runs headless.
```
--cli --url <jdbc-url> --user <name> --password-env <VAR> (never a password flag)
--schema <name> (default public) --tables <t1,t2> --hide <table.col,...> --filter <table.col,...>
--plan <file> --out <dir> (required) --package <java.pkg> (default <db>mcp)
--server-name <name> (default <db>-mcp) --overwrite --ai --dry-run (INTROSPECT, PLAN, VALIDATE, print tools; write nothing)
--check --sync --watch --interval <seconds> (drift; --interval default 60, min 5, only with --watch)
```
Progress printed to stderr. Exit codes: 0 ok, 1 user error, 2 DB connection error, 3 validation failure, 4 compile failure, 5 I/O failure, 6 schema drift (`--check`), 130 cancelled (Ctrl+C shutdown hook sets token).

## 13. Optional AI step
AI improves titles and descriptions ONLY. Never changes SQL, params, tool names.
- `AiClient`: `CompletableFuture<String> complete(String system, String user)`.
- `OpenAiCompatibleClient`: POST `{AI_BASE_URL}/chat/completions` via `HttpClient`. Config env `AI_BASE_URL`, `AI_API_KEY`, `AI_MODEL` or GUI Settings dialog (key in memory only).
- `DescriptionEnhancer`: one request per table (all its tools), in parallel, max 4 concurrent (Semaphore), 30 s timeout, 1 retry with backoff on 429/5xx.
- Prompt input: table name, columns, types, comments, FKs, current tools + deterministic descriptions. NEVER send row data.
- Model answers strict JSON `{"tools":[{"name","title","description"}]}`; parse with Jackson; on parse failure/unknown names keep deterministic text + log warning.
- Limits: description <=400 chars, title <=60, strip markdown.
- GUI: per-tool diff (old/new) with Accept/Reject and "Accept all".
- Not configured: button disabled with tooltip; stage SKIPPED.

## 14. Milestones and acceptance
Build strictly in order; each ends with green tests and a the Design Decisions section of `report/SchemaToMCP-Report.pdf` note for any deviation.

- **M0 skeleton**: Maven project, Java 21, deps per section 4, `Launcher` starting an empty JavaFX window, `--cli` prints usage, `sample-db/shop.sql`, README with `docker run` command for Postgres. Accept: `mvn -q verify` passes; `mvn javafx:run` opens window; `java -jar target/schema-to-mcp.jar --cli --help` prints usage.
- **M1 pool + introspection**: ConnectionConfig, SimpleConnectionPool, SchemaIntrospector, model records, TypeResolver. Accept: pool unit tests pass; integration test vs shop.sql returns exact expected tables/columns/PKs/FKs (composite PK on order_items)/uniques/indexes/enum values; introspection uses >1 worker thread (test asserts it).
- **M2 planner**: NamingStrategy, QueryBuilder, ToolPlanner, Selection defaults, PlanFile. Accept: golden test: planning shop.sql yields exactly section 16.2 tools (names, order, SQL); determinism test; hidden column never in any SQL/schema; reserved-word table quoted; plan file round-trips and has no password.
- **M3 validate/render/compile/publish/CLI**: QueryValidator, CodeGenerator + templates, CompileChecker, AtomicPublisher, Manifest, CliMain. Accept: `--cli` generates from shop.sql; all queries pass EXPLAIN; sources compile in-process; `mvn -q package` in output works; injected exception during RENDER leaves no output and no staging dir; `--overwrite` backs up existing; manifest hashes match.
- **M4 generated server protocol**: templates for McpServer, dispatcher, transports, Database, tools. Accept: integration test starts generated jar in HTTP and stdio mode and runs initialize, tools/list, tools/call for >=1 tool of each kind; error codes verified; stdout only JSON-RPC lines in stdio mode; MCP Inspector check documented in the report.
- **M5 GUI shell, Connect, Schema Map**: MainWindow, FxProgressAdapter, ConnectScreen, SchemaMapScreen, MermaidView, ErDiagramBuilder. Accept: connect, pick schema, progress, ER diagram offline, toggles update diagram, UI responsive during introspection, Cancel works.
- **M6 Tool Map + Generate**: ToolMapScreen, ToolDiagramBuilder, GenerateScreen. Accept: diagram renders; live name validation; per-stage progress + log; Cancel during RENDER rolls back; success card shows timing + speedup.
- **M7 Test screen**: ServerProcess, McpTestClient, TestScreen. Accept: start server, live tools list, call `get_customer_by_id id=1` returns row, missing id gives isError; closing app kills server.
- **M8 AI**: AiClient, OpenAiCompatibleClient, DescriptionEnhancer, GUI diff, `--ai`. Accept: unconfigured => SKIPPED and all works; mock HTTP server test shows parallel per-table requests; bad JSON falls back; SQL unchanged.
- **M9 polish/demo**: README with screenshots, the report (maps each advanced concept to class+method), cleanup.

Definition of done: all acceptance pass; `mvn verify` green; no `javafx` imports outside `gui` and `app/GuiMain`; no password/API key/credential URL in any generated file, plan file or log (test greps output for test password).

## 15. Testing
Unit: TypeResolver, NamingStrategy, QueryBuilder, ToolPlanner, Template, SimpleConnectionPool (fake connections), AtomicPublisher (`@TempDir`), JSON-RPC parsing. Integration: introspection, validation, CLI generation, generated server over stdio+HTTP (Testcontainers `PostgreSQLContainer` loading `sample-db/shop.sql`). Golden files: `src/test/resources/golden/shop-plan.json`, rendered `CustomerTools.java`; `-Dgolden.update=true` regenerates. GUI: manual checklist in the report. Fallback when Docker unavailable: read `TEST_DB_URL`, `TEST_DB_USER`, `TEST_DB_PASSWORD`; if neither, skip with JUnit `Assumptions`.

## 16. Sample database

### 16.1 `sample-db/shop.sql`
```sql
CREATE TYPE order_status AS ENUM ('pending', 'paid', 'shipped', 'cancelled');

CREATE TABLE customers (
    id          BIGSERIAL PRIMARY KEY,
    name        VARCHAR(120) NOT NULL,
    email       VARCHAR(200) NOT NULL UNIQUE,
    country     VARCHAR(2)   NOT NULL,
    password_hash TEXT       NOT NULL,
    created_at  TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE INDEX idx_customers_country ON customers(country);
COMMENT ON TABLE customers IS 'People who place orders in the shop.';

CREATE TABLE products (
    id          BIGSERIAL PRIMARY KEY,
    sku         VARCHAR(40) NOT NULL UNIQUE,
    name        VARCHAR(200) NOT NULL,
    price       NUMERIC(10,2) NOT NULL,
    active      BOOLEAN NOT NULL DEFAULT true,
    attributes  JSONB
);

CREATE TABLE orders (
    id          BIGSERIAL PRIMARY KEY,
    customer_id BIGINT NOT NULL REFERENCES customers(id),
    amount      NUMERIC(12,2) NOT NULL,
    status      order_status NOT NULL DEFAULT 'pending',
    placed_at   TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX idx_orders_customer ON orders(customer_id);

CREATE TABLE order_items (
    order_id    BIGINT NOT NULL REFERENCES orders(id),
    product_id  BIGINT NOT NULL REFERENCES products(id),
    quantity    INT NOT NULL CHECK (quantity > 0),
    unit_price  NUMERIC(10,2) NOT NULL,
    PRIMARY KEY (order_id, product_id)
);

-- Seed data: at least 20 customers across 4 countries, 10 products,
-- 50 orders with mixed statuses, 120 order_items. Generate with
-- INSERT ... SELECT FROM generate_series so the file stays short.
```

### 16.2 Expected tools (default selection; `customers.password_hash` hidden by default)
```
get_customer_by_id(id)
get_customer_by_email(email)
list_customers(limit?, offset?)
list_customers_by_country(country, limit?, offset?)
get_order_item_by_order_id_and_product_id(order_id, product_id)
list_order_items(limit?, offset?)
list_order_items_by_order_id(order_id, limit?, offset?)
list_order_items_by_product_id(product_id, limit?, offset?)
get_order_by_id(id)
list_orders(limit?, offset?)
list_orders_by_customer_id(customer_id, limit?, offset?)
list_orders_by_status(status, limit?, offset?)
get_product_by_id(id)
get_product_by_sku(sku)
list_products(limit?, offset?)
list_products_by_active(active, limit?, offset?)
```
16 tools. Order: tables by name (customers, order_items, orders, products), then kind order from 9.2, then column name. `products.attributes` (jsonb) returned but not filterable. `order_items.order_id` is an FK so it yields LIST_BY_FK, not LIST_BY_COLUMN. If the planner disagrees with this list, fix the planner, not the list, unless section 9 is contradictory; then record in the Design Decisions section of `report/SchemaToMCP-Report.pdf` and update the golden file.

## 17. Implementation rules
1. Read this whole spec first. Work milestone by milestone. 
2. No dependencies beyond section 4 without a reason in the Design Decisions section of `report/SchemaToMCP-Report.pdf`.
3. Engine free of JavaFX. UI updates only via `FxProgressAdapter` + `Platform.runLater`.
4. Never build SQL by concatenating values. Identifiers quoted via `QueryBuilder.quoteIdent`. Values always `?`.
5. Never log/write passwords or API keys. Mask as `****` in `toString()`.
6. Implement custom pool, parallel introspection, parallel validation, atomic publish, HTTP test client by hand (graded).
7. Small classes (< ~300 lines). Public classes/methods get Javadoc.
8. Ambiguity: pick the simplest option satisfying acceptance; record in the Design Decisions section of `report/SchemaToMCP-Report.pdf`.
9. Do not implement anything in 3.2.
10. Every bug fix gets a regression test.
