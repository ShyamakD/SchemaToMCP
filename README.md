# SchemaToMCP

SchemaToMCP is a Java desktop tool that connects to a PostgreSQL database, introspects its schema,
plans MCP tools per selected table/relationship, and generates a standalone Java project: a working
MCP server exposing those tools. Output is validated (every SQL query checked with `EXPLAIN`,
generated sources compiled in-process) and can be tested from the GUI.

The tool itself is **not** an MCP server — it *builds* MCP servers. The primary interface is a
JavaFX GUI with five screens (Connect, Schema Map, Tool Map, Generate, Test); a thin CLI exists for
scripting and tests. Both share one UI-free engine.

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
| `--list-history` | List remembered projects (newest first) and exit; no database connection needed |

Progress is printed to stderr. Exit codes: `0` ok, `1` user error, `2` DB connection error,
`3` validation failure, `4` compile failure, `5` I/O failure, `130` cancelled.

## Reopening a project

Every successful generation is remembered in a per-user history file at
`~/.schematomcp/history.json`. Each entry stores the project name, output directory, plan path,
sanitized JDBC URL, schema, user, tool count and generation time. **The password is never stored.**

There are three ways to reopen a project:

- **Recent projects** on the Connect screen lists remembered projects; select one and choose
  **Open selected**, or use **Browse plan...** to pick any `.schematomcp/plan.json` file.
- **File > Open plan...** opens a plan file directly.
- **File > Open recent** lists the same projects and offers **Clear list**.

Opening a project reloads the saved JDBC URL, user, schema, table selection and tool edits, then
asks for the password to reconnect. The schema is introspected again and the saved edits are merged
by tool key, so missing and newly discovered tools are reported instead of being silently dropped.

For headless reruns use `--plan <file>` together with `--url`, `--user` and `--password-env`;
`--list-history` prints the remembered projects and exits without connecting.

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
- [docs/DECISIONS.md](docs/DECISIONS.md) — deviation log
- [docs/DEMO.md](docs/DEMO.md) — demo script and manual checklists

## Third-party code

- Mermaid 11.17.2 (MIT licence, see `src/main/resources/web/mermaid.LICENSE`) is bundled in `src/main/resources/web/` so diagrams render offline. Source and SHA-256 are in `mermaid.VERSION`.
