# Decisions

| Date | Decision | Reason |
|---|---|---|
| 2026-12-07 | SPEC.md v1.0 is the baseline for this project. | Establishes the reference requirements; any deviation from it is recorded in this table. |
| 2026-12-08 | The GUI reads the optional AI settings from the `AI_BASE_URL`, `AI_API_KEY` and `AI_MODEL` environment variables only; there is no settings dialog. | Section 13 allows either environment variables or a settings dialog. Environment-only keeps the API key out of the UI, logs and files and avoids persisting secrets. |
