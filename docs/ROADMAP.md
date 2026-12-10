# Roadmap

Work that is planned but not started. Items are in the order they are expected to be done.

## Next

### Small GUI fixes
- Clear message when the output folder is not empty (today: "I/O error: <path>").
- Overwrite guard: only allow a folder that is empty or already holds `.schematomcp/manifest.json`.
- Give the Log panel on the Generate screen a usable height.
- Remove the stray "JDBC URL" label on the Connect screen when the checkbox is unticked.

## Planned features

Done so far: optional HTTP bearer-token authentication and request size/concurrency limits in the generated server; schema drift detection (`--check`, `--sync`, `--watch`) with a saved `.schematomcp/schema.json` snapshot and tool edits carried over by restore. Still open below; the remaining gap in the limits work is a test for the concurrent-request cap (HTTP 503).

Open for schema drift:
- Restarting a generated server after a sync: the GUI Test screen now restarts a server it started automatically; servers started outside the app still need a manual restart.
- A runtime guard in the generated server that disables broken tools and sends `notifications/tools/list_changed`.

### 1. Tenant isolation
For databases where several tenants share tables.

- One tenant column is named at generation time (`--tenant-column tenant_id`).
- Every generated query on a table that has the column gets `AND <column> = ?`, bound from the server's context and never from tool arguments. The context is `MCP_TENANT_ID` for stdio and an `X-Tenant-Id` header for HTTP.
- Tables without the column are left out of the tools by default. A table can be marked shared in the plan.
- A missing tenant id returns an error and runs no query.
- Second layer: the generator also writes `rls.sql` (row-level security policies) and the server sets `app.tenant_id` per transaction, so Postgres enforces the boundary even if the application layer is wrong.
- Builds on the HTTP bearer token: the tenant should come from the authenticated token (one token per tenant), not from a header anyone can set.
- Tests: two tenants' rows (tenant A never sees B), missing tenant id, `rls.sql` applies cleanly.

### Measured comparison
Run the same set of questions against a generic SQL MCP server and a generated one. Compare task success, tokens per task, invalid-query rate and tool calls per task. Record the results in `DEMO.md`.

## Later
- M8: optional step that improves tool descriptions.
- M9: polish; concept-mapping table in `DEMO.md`.
- File > Open plan in the GUI.
- Split source files over 300 lines (`SchemaMapScreen`, `MainWindow`, `GenerationPipeline`, `ToolTableView`).
- Version 2: richer generated server code and a client.
