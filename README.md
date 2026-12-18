# SchemaToMCP

SchemaToMCP is a Java desktop tool that connects to a PostgreSQL database, introspects its schema,
plans MCP tools per selected table/relationship, and generates a standalone Java project: a working
MCP server exposing those tools. Output is validated (every SQL query checked with `EXPLAIN`,
generated sources compiled in-process) and can be tested from the GUI.

The tool itself is **not** an MCP server — it *builds* MCP servers. The primary interface is a
JavaFX GUI that opens on a Projects home listing remembered projects, with five wizard screens
(Connect, Schema Map, Tool Map, Generate, Test); a thin CLI exists for scripting and tests. Both
share one UI-free engine.

Full requirements and design: see [SPEC.md](SPEC.md).

## Prerequisites

- **JDK 21** (JavaFX 21 does not start on newer JDKs such as 27; use `./run-gui.sh` to launch the GUI on JDK 21)
- **Maven 3.9+**
- **Docker** (for the sample database and Testcontainers-based tests)

## Sample database (PostgreSQL 16)

Start Postgres 16 loaded with the sample schema and seed data from `sample-db/shop.sql`:

```bash
docker run -d --name schematomcp-pg \
  -e POSTGRES_PASSWORD=shop \
  -e POSTGRES_DB=shop \
  -p 5432:5432 \
  -v "$PWD/sample-db/shop.sql:/docker-entrypoint-initdb.d/shop.sql:ro" \
  postgres:16
```

Connection details for the GUI/CLI: host `localhost`, port `5432`, database `shop`, user `postgres`,
password `shop`.

## Build and run

```bash
# Build and run all tests
mvn -q verify

# Launch the JavaFX GUI
mvn javafx:run

# CLI usage
java -jar target/schema-to-mcp.jar --cli --help
```

## CLI flags

| Flag | Description |
|---|---|
| `--cli` | Run headless (no args launches the GUI) |
| `--url <jdbc-url>` | JDBC URL of the database |
| `--user <name>` | Database user |
| `--password-env <VAR>` | Name of the environment variable holding the password (never a password flag) |
| `--schema <name>` | Schema to introspect (default `public`) |
| `--tables <t1,t2>` | Comma-separated tables to expose (default: all) |
| `--hide <table.col,...>` | Columns to hide (never selected or returned) |
| `--filter <table.col,...>` | Extra columns to allow as filters |
| `--plan <file>` | Plan file to load (`.schematomcp/plan.json`) |
| `--out <dir>` | Output directory for the generated project (required) |
| `--package <java.pkg>` | Java package for generated code (default `<db>mcp`, e.g. `shopmcp`) |
| `--server-name <name>` | Generated server name (default `<db>-mcp`) |
| `--overwrite` | Back up and replace an existing output directory |
| `--ai` | Enable the optional AI description-improvement step (needs `AI_BASE_URL`, `AI_API_KEY`, `AI_MODEL`) |
| `--dry-run` | INTROSPECT, PLAN, VALIDATE, print tools; write nothing |
| `--check` | Report schema drift for a generated project; writes nothing (exit 6 when drift is found) |
| `--sync` | Regenerate a generated project from the live schema, restoring tool edits |
| `--watch` | Poll for schema changes and sync on drift (Ctrl+C to stop) |
| `--interval <seconds>` | Poll interval for `--watch` (default 60, minimum 5) |
| `--list-history` | List remembered projects (newest first) and exit; no database connection needed |

Progress is printed to stderr. Exit codes: `0` ok, `1` user error, `2` DB connection error,
`3` validation failure, `4` compile failure, `5` I/O failure, `6` schema drift, `130` cancelled.

## Projects home

The GUI opens on the **Projects** screen. Each remembered project is a card with its display
name, folder, database and schema, enabled tool count and when it was generated. A card offers:

| Action | Effect |
|---|---|
| **Open** | Reopen the project in the wizard. Disabled when the saved plan file is missing. |
| **Inspect** | Show the details panel: remembered connection, enabled tools from `plan.json`, tables in the saved snapshot, and **Check for changes...**, which asks for the password and runs a drift check without writing anything. |
| **Rename...** | Change the display name only; the generated server name stays the same. |
| **Edit connection...** | Update the remembered JDBC URL, user and schema in the history and in `plan.json`. The password is never stored. |
| **Show in Finder** | Reveal the project folder in the platform file manager. |
| **Remove from list** | Forget the project in the history. The project folder is not touched. |
| **Delete project...** | Move the project folder to the platform Trash after confirmation; it can be restored from the Trash. |

**New project** starts a fresh wizard run and **Import plan...** opens an existing
`.schematomcp/plan.json`. **File > Projects** returns to the home screen.

## Reopening a project

Every successful generation is remembered in a per-user history file at
`~/.schematomcp/history.json`. Each entry stores the project name (and an optional display name),
output directory, plan path, sanitized JDBC URL, schema, user, tool count and generation time.
**The password is never stored.**

The GUI starts on the **Projects** home, so reopening a project usually means opening its card
there. **Import plan...** on that screen, **File > Open plan...** and **File > Open recent** open a
saved `.schematomcp/plan.json` as well; the Connect screen also lists recent projects.

Opening a project reloads the saved JDBC URL, user, schema, table selection and tool edits, then
asks for the password to reconnect. The schema is introspected again and the saved edits are merged
by tool key, so missing and newly discovered tools are reported instead of being silently dropped.

For headless reruns use `--plan <file>` together with `--url`, `--user` and `--password-env`;
`--list-history` prints the remembered projects and exits without connecting.

## Live updates

While a project is open, the GUI checks the connected database every 5 seconds. The **Live**
toggle and **Auto-regenerate** checkbox in the status bar control this; both are on by default.

When the schema changed, the notice banner shows a summary such as
`Database changed at 12:34:56: customers.email removed, audit_log added`, and the Schema Map and
Tool Map refresh in place. Existing table and column choices are kept, including columns you
un-hid; removed tables and columns are dropped; new tables are exposed with sensitive-looking
columns hidden; and a newly added sensitive column in an existing table is hidden. Tool names,
titles, descriptions and enabled flags you edited are preserved.

If the project has already been generated, it is regenerated automatically with a backup of the
previous output (`<out>.bak-<timestamp>`), and a server running on the Test screen is restarted so
its tool list matches the new sources. The same failing schema is not retried: after a failed
regeneration the monitor waits for the next schema change. Turn **Auto-regenerate** off to refresh
the maps only, or **Live** off to stop polling.

## Keeping a server in sync with the database

Every generation writes `.schematomcp/schema.json`: a normalized snapshot of the introspected
schema with row estimates and the server version removed, and tables and foreign keys sorted.
Hidden columns, and unique constraints, indexes or foreign keys that reference them, are left out,
so the snapshot never contains a hidden column name. The snapshot is listed in the manifest.

`--check` compares the live database with that snapshot and the saved plan. Drift is grouped as:

- **BREAKING:** a table, column, type, enum, primary key or foreign key used by an enabled tool was
  removed or changed.
- **ADDITIVE:** a new table, column or foreign key.
- **MINOR:** comments, nullability, defaults, lengths, or removals no enabled tool uses.

The live schema is filtered with the project's saved selection first, so hidden columns never show
up as drift. Projects generated before the snapshot existed have no `schema.json`; they are
compared against the tools in `plan.json` only, and the report says so.

```bash
$ java -jar target/schema-to-mcp.jar --cli --check --out shop-mcp --password-env PGPASSWORD
Schema drift: 1 breaking, 1 additive, 1 minor
BREAKING
  orders.amount: column removed (tools: get_order_by_id, list_orders)
ADDITIVE
  shipments: new table
MINOR
  products.name: nullable changed
$ echo $?
6
```

The JDBC URL, user and schema default to the values saved in `plan.json`, so `--out` and
`--password-env` are usually enough. `--check` prints the report and writes nothing; exit code 0
means no drift and 6 means drift, so it can run in CI.

`--sync` re-plans from the live schema with the saved selection and keeps tool edits (name, title,
description, enabled) by tool key. Tools that no longer work are dropped. New tables are
auto-exposed with sensitive-looking columns hidden, and newly added sensitive columns are hidden
too. It then runs the normal validate (`EXPLAIN`), compile and atomic publish, backing up the old
project to `<out>.bak-<timestamp>`. A failed sync leaves the project untouched; with no drift it
prints "Schema unchanged; nothing to do."

```bash
$ java -jar target/schema-to-mcp.jar --cli --sync --out shop-mcp --password-env PGPASSWORD
```

`--watch` polls every 60 seconds by default (`--interval <seconds>`, minimum 5) and syncs when the
schema changes. The same failing schema is not retried every interval, database errors are retried,
and Ctrl+C stops it.

```bash
$ java -jar target/schema-to-mcp.jar --cli --watch --out shop-mcp --interval 30 --password-env PGPASSWORD
```

Only one of `--check`, `--sync` and `--watch` can be used at a time; they cannot be combined with
`--plan` or `--dry-run`, and `--interval` only applies to `--watch`.

`--sync` and `--watch` regenerate source but do not rebuild or restart a running generated server,
which keeps the old build. Rebuild and restart it to pick up the changes. In the GUI, a server
started on the Test screen is restarted automatically after a live regeneration.

## Optional AI descriptions

With `--ai` (CLI) or the **Improve descriptions with AI** button (Tool Map screen), SchemaToMCP can
ask an OpenAI-compatible chat completion endpoint to rewrite tool titles and descriptions so they
read better. It is entirely optional: everything works without it, and when it is not configured the
step is simply skipped.

Configuration is read from three environment variables only:

- `AI_BASE_URL` — base URL of the endpoint, for example `https://api.openai.com/v1`
- `AI_API_KEY` — API key sent as a bearer token
- `AI_MODEL` — model name, for example `gpt-4o-mini`

The AI step **never changes SQL, parameters or tool names** — only titles and descriptions. It is
sent schema metadata only (table and column names, types, comments, foreign keys and the current
tool texts); **no row data is ever sent**. If a request fails, the deterministic text is kept and a
warning is logged. The API key is never printed, logged or written to any file.

## Documentation

- [SPEC.md](SPEC.md) — full build specification
- [report/SchemaToMCP-Report.pdf](report/SchemaToMCP-Report.pdf) — project report (design, concepts, decisions, future work)

## Third-party code

- Mermaid 11.17.2 (MIT licence, see `src/main/resources/web/mermaid.LICENSE`) is bundled in `src/main/resources/web/` so diagrams render offline. Source and SHA-256 are in `mermaid.VERSION`.
