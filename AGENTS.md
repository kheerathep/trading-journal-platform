# Trading Journal Platform — Always-On Workspace Rules

These rules apply unconditionally to every phase and every task in this repository.
For phase-by-phase specs, addendums, and cut lists, also read `.agents/skills/trading-journal-rules/SKILL.md`.

## Global Rules
- Work only on the current phase. Do not modify earlier-phase code without telling the user which file and why.
- **Money & MT5 IDs:** `BigDecimal` / `DECIMAL` only — never `double` or `float`. In JSON, money (`BigDecimal.toPlainString()`) and MT5 tickets/IDs are strings.
- **UTC & Secrets:** All timestamps are UTC (`DATETIME(3)` in MySQL, `Instant` in Java, ISO-8601 UTC in JSON). Never log passwords, `Authorization`, or `X-Integration-Token` headers. Never commit real secrets or webhook URLs.
- **Ownership / IDOR:** Every query on user data is scoped by authenticated `userId`; foreign resources return `404` (never `403`).
- **Flyway:** Never edit an applied migration; schema changes go into a new `V{n}` file.
- **Frontend:** `types/` separated from UI; no hardcoded mock data in pages.
- **MT5 Sync is Read-Only:** No order execution, no signals, no broker credentials.
- **End of Phase:** List files changed, run the verification commands, report REAL output. Never claim tests pass unless you ran them. Stop and wait for user approval.

## Additional Engineering Rules
- **Database Tests:** Tests that touch the DB use **Testcontainers MySQL 8**, never H2.
- **Post-Commit Listeners:** Any event listener that writes to the DB MUST use `@TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)` + `@Transactional(propagation = Propagation.REQUIRES_NEW)`, wrapped in `try/catch` that logs and never rethrows into the caller.
- **No Catch-and-Continue on `DataIntegrityViolationException`:** Never catch `DataIntegrityViolationException` inside a transaction to continue (it marks the transaction rollback-only). Pre-select existing keys and insert only new rows; unique keys are the last-resort safety net.
- **`account_mode` Source of Truth:** `account_mode` (`HEDGING` / `NETTING`) is reported by the EA (`ACCOUNT_MARGIN_MODE`), never entered by the user.
- **Spike Rule (30-min Cap):** If a mapping/config problem blocks progress for >30 minutes, switch to the simpler fallback, tell the user what was chosen and why, and continue.
