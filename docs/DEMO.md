# Demo

## Demo script

1. Start the sample database (see README docker run command).
2. Launch the app (`mvn javafx:run` or `java -jar target/schema-to-mcp.jar`).
3. Connect screen: enter connection details, Test connection, pick schema, Next.
4. Schema Map: inspect tables/columns, toggle exposure, verify the ER diagram updates.
5. Tool Map: review planned tools, edit a name/description, set output options.
6. Generate: run the pipeline, watch per-stage progress, cancel once to show rollback.
7. Test: start the generated server, call `get_customer_by_id` with `id=1`.
8. (Optional) CLI run: `java -jar target/schema-to-mcp.jar --cli ... --dry-run`.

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

## MCP Inspector check

TODO
