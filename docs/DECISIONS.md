# Decisions

| Date | Decision | Reason |
|---|---|---|
| 2026-12-07 | SPEC.md v1.0 is the baseline for this project. | Establishes the reference requirements; any deviation from it is recorded in this table. |
| 2026-12-08 | The GUI reads the optional AI settings from the `AI_BASE_URL`, `AI_API_KEY` and `AI_MODEL` environment variables only; there is no settings dialog. | Section 13 allows either environment variables or a settings dialog. Environment-only keeps the API key out of the UI, logs and files and avoids persisting secrets. |
| 2026-12-08 | Project history is kept per user in `~/.schematomcp/history.json`; opening a project re-introspects the database and merges saved tool edits by tool key instead of replaying saved SQL. | Re-introspection keeps generated code consistent with the current schema, while key-based merging preserves user edits; missing and newly created tools are reported rather than silently dropped. |
| 2026-12-08 | Generated-server bearer-token authentication is opt-in but mandatory when the HTTP bind host is not loopback; body-size and concurrency limits have safe defaults (1 MiB and 32). | Loopback development stays frictionless while non-loopback exposure cannot accidentally happen without a token; bounded bodies and in-flight requests keep a minimal server from being exhausted by default. |
