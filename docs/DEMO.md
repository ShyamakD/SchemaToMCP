# Demo

## Demo script

1. Start the sample database (see README docker run command).
2. Launch the app (`mvn javafx:run` or `java -jar target/schema-to-mcp.jar`). The Projects home opens.
3. Click **New project**, then on the Connect screen enter connection details, Test connection, pick schema, Next.
4. Schema Map: inspect tables/columns, toggle exposure, verify the ER diagram updates.
5. Tool Map: review planned tools, edit a name/description, set output options.
6. Generate: run the pipeline, watch per-stage progress, cancel once to show rollback.
7. Test: start the generated server, call `get_customer_by_id` with `id=1`.
8. (Optional) CLI run: `java -jar target/schema-to-mcp.jar --cli ... --dry-run`.

## Schema drift demo

Generate a project from the sample database once:

```bash
java -jar target/schema-to-mcp.jar --cli \
  --url jdbc:postgresql://localhost:5432/shop --user postgres --password-env PGPASSWORD \
  --out shop-mcp --overwrite
```

### Live updates in the GUI

1. Launch the app (`mvn javafx:run`). The **Projects** home lists `shop-mcp`; click **Open** and
   enter the database password.
2. Open the **Test** screen and click **Start server**. Call `get_customer_by_id` with `id=1` once
   so the tool list and a working call are visible.
3. In a terminal, change the schema (the sample tables are `customers`, `products`, `orders` and
   `order_items`):

```bash
psql -h localhost -U postgres -d shop <<'SQL'
ALTER TABLE products ADD COLUMN weight_kg NUMERIC(6,2);
ALTER TABLE orders DROP COLUMN amount;
ALTER TABLE orders ALTER COLUMN placed_at DROP NOT NULL;
COMMENT ON TABLE customers IS 'Changed comment.';
SQL
```

4. Watch the app for about 5 seconds (it polls every 5 seconds), without reopening the project:
   - the status bar shows `Live: database changed <time>` and the banner summarizes the change;
   - the **Tool Map** refreshes: tools that referenced `orders.amount` no longer show it, the
     new `products.weight_kg` column appears in the `products` tools, and edited names,
     descriptions and enabled flags are kept;
   - the project is regenerated with a backup (`shop-mcp.bak-<timestamp>`) and the server on the
     **Test** screen restarts with the updated tool list.
5. Toggle **Auto-regenerate** off in the status bar and repeat an ALTER: the maps still refresh,
   but the project and the running server stay as they are until you regenerate manually. Toggle
   **Live** off to stop polling altogether.

### CLI check, sync and watch

The same project can be checked and synced without the GUI:

```bash
java -jar target/schema-to-mcp.jar --cli --check --out shop-mcp --password-env PGPASSWORD
echo "exit: $?"   # 6: drift
java -jar target/schema-to-mcp.jar --cli --sync --out shop-mcp --password-env PGPASSWORD
java -jar target/schema-to-mcp.jar --cli --check --out shop-mcp --password-env PGPASSWORD
echo "exit: $?"   # 0: the snapshot now matches the live schema
```

Watch mode (Ctrl+C to stop). While it runs, add another column in a second shell:

```bash
java -jar target/schema-to-mcp.jar --cli --watch --out shop-mcp --interval 10 --password-env PGPASSWORD
# second shell:
psql -h localhost -U postgres -d shop -c "ALTER TABLE products ADD COLUMN warranty_months INT;"
```

The CLI only regenerates source: rebuild and restart the generated server yourself. The GUI
restarts a server it started on the Test screen automatically.

## Mapping of advanced concepts to classes and methods

| Concept | Class | Method |
|---|---|---|
| JDBC | TODO | TODO |
| Multithreading | TODO | TODO |
| Networking | TODO | TODO |
| Advanced file I/O | TODO | TODO |

## Manual GUI checklist

### M5 — GUI shell, Connect, Schema Map
- [ ] Connect with valid credentials succeeds
- [ ] Schema can be picked after a successful test
- [ ] Introspection shows progress ("Reading table N of M: ...")
- [ ] ER diagram renders offline
- [ ] Toggling tables/columns updates the diagram
- [ ] UI stays responsive during introspection
- [ ] Cancel works during introspection

### M6 — Tool Map + Generate
- [ ] Tool flowchart diagram renders
- [ ] Tool name is validated live against the regex and uniqueness
- [ ] Per-stage progress and live log shown
- [ ] Cancel during RENDER rolls back (no output, no staging dir)
- [ ] Success card shows timing and parallel speedup

### M7 — Test screen
- [ ] Start server button starts the generated server
- [ ] Live tools list populated
- [ ] `get_customer_by_id` with `id=1` returns a row
- [ ] Missing id returns `isError`
- [ ] Closing the app kills the server process

### Projects home
- [ ] The app opens on Projects and lists remembered projects as cards
- [ ] Open reopens a project (disabled when the plan file is missing)
- [ ] Inspect shows the details panel and Check for changes runs a drift check
- [ ] Rename changes only the display name and survives a regeneration
- [ ] Edit connection updates the remembered URL, user and schema
- [ ] Show in Finder reveals the project folder
- [ ] Remove from list forgets the project but leaves the folder on disk
- [ ] Delete project asks first and moves the folder to the Trash
- [ ] New project starts a fresh wizard run
- [ ] Import plan opens an existing `plan.json`

### Live updates
- [ ] Live and Auto-regenerate are on by default in the status bar
- [ ] A schema change refreshes the Schema Map and Tool Map within ~5 s
- [ ] Edited tool names, descriptions and enabled flags survive the refresh
- [ ] A new table is exposed with its sensitive-looking columns hidden
- [ ] A newly added sensitive column in an existing table is hidden
- [ ] The project is regenerated with a backup when Auto-regenerate is on
- [ ] A running Test-screen server restarts with the updated tool list
- [ ] A failing regeneration is not retried until the schema changes again
- [ ] Turning Live off stops polling; turning Auto-regenerate off skips regeneration

### Schema drift (reopen)
- [ ] Reopening a project whose schema changed shows "Schema changed since last generation" on the Tool Map
- [ ] "Show changes" opens a dialog listing the breaking, additive and minor items
- [ ] Regenerating with Overwrite ticked updates the project and clears the banner

## MCP Inspector check

TODO
