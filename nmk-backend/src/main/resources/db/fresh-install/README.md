# NMK Opticals fresh-install schema package — TiDB Cloud Starter

**Status: imported into production on 2026-12-18.** The four-file TiDB baseline is installed in the empty `nmk_opticals` database. The production inventory was verified at 74 base tables and 85 foreign keys. The restricted runtime account `g6v92PkhnrfLjNH.nmk_app` was created; `SHOW GRANTS` returned 75 rows (74 table-level GRANT statements plus the account-level USAGE entry). Continue with Render connectivity and application startup validation; do not replay the schema files.

## Target and data policy

- TiDB Cloud Starter, MySQL compatibility, currently reported by the cluster as TiDB v8.5.3.
- A newly created, completely empty database. No historical customers, orders, sales, suppliers, products, stock, payments, eye-test visits, prescription orders, or WhatsApp messages are copied.
- The owner administrator is created separately by backend environment-variable bootstrap. No credentials are stored in SQL.
- Create the first store location and register manually in Location Management after administrator login.
- The cluster's CHECK constraint feature must be enabled; the user has enabled it and verified `@@GLOBAL.tidb_enable_check_constraint = 1`.

## Ordered files

1. `001-jpa-owned-tables.sql` — 50 JPA-exported table definitions from the supplied MySQL 8.0.46 schema-only export.
2. `002-sql-owned-foundation-tables.sql` — 7 SQL-owned foundation tables.
3. `003-sql-owned-feature-tables.sql` — 17 SQL-owned feature tables and required empty-system singleton rows.
4. `004-final-state-deltas-tidb.sql` — TiDB-specific final-state columns, constraints, indexes, foreign keys, and audit-chain sentinel. **Do not run the MySQL `004-final-state-deltas.sql` on TiDB.**
5. `005-tidb-runtime-privileges.sql` — creates the restricted `nmk_app` runtime account and grants business-table DML; audit events receive SELECT/INSERT only. Run as a cluster account allowed to create users and grant privileges. Replace the password placeholder with a unique strong password; never commit or share it.

## TiDB-specific differences and remaining validation

- TiDB does not support MySQL triggers. The TiDB delta file omits audit triggers. The runtime account is deliberately denied UPDATE/DELETE on `admin_audit_events`; verify those denials using the application account.
- TiDB CHECK constraints are disabled by default on some configurations. This cluster has explicitly enabled them. Confirm this remains true before installation.
- The disposable feature probe has passed for a stored generated column referencing a regular column, a unique index on that generated column, a REGEXP CHECK constraint, and `ALTER TABLE ... DROP CONSTRAINT`. This does not validate the full schema.
- The JPA export uses `utf8mb4_0900_ai_ci`; confirm the collation exists on this cluster before importing.
- Completed against TiDB preflight: the four-file DDL import produced 74 tables and 85 foreign keys; production-profile Hibernate schema validation passed; the admin login and audit integrity endpoint passed; disposable location/register creation and POS shift open/current retrieval passed after replacing Hibernate `FOR UPDATE OF alias` locks with native `FOR UPDATE` queries.
- Completed against production `nmk_opticals`: all four schema files imported; 74 tables and 85 foreign keys verified; runtime grants applied and `SHOW GRANTS` returned 75 rows. The production application has not yet been deployed to Render.
- Not yet exercised end-to-end on TiDB: cash movement and shift close, all POS/procurement/online checkout workflows, and the full browser journey. Perform manual UI testing after backend and frontend deployment.
- Do not assume MySQL CI results establish TiDB compatibility.

## Preflight execution record — disposable database

The preflight rehearsal described below has been completed. Keep these commands as a recovery/reference record only; do not rerun them against the production database.

First create a temporary empty database in TiDB Cloud, for example:

```sql
CREATE DATABASE nmk_opticals_preflight
  CHARACTER SET utf8mb4
  COLLATE utf8mb4_0900_ai_ci;
SHOW COLLATION LIKE 'utf8mb4_0900_ai_ci';
```

Use the TiDB Cloud connection details and TLS configuration from the downloaded CA certificate. From the backend repository root, run each file in order using the MySQL client. Replace `<host>`, `<port>`, and `<username>` with the cluster connection values. The client will prompt for the password.

```powershell
cmd /c 'mysql -h <host> -P <port> -u <username> -p --ssl-mode=VERIFY_IDENTITY nmk_opticals_preflight < "nmk-backend/src/main/resources/db/fresh-install/001-jpa-owned-tables.sql"'
cmd /c 'mysql -h <host> -P <port> -u <username> -p --ssl-mode=VERIFY_IDENTITY nmk_opticals_preflight < "nmk-backend/src/main/resources/db/fresh-install/002-sql-owned-foundation-tables.sql"'
cmd /c 'mysql -h <host> -P <port> -u <username> -p --ssl-mode=VERIFY_IDENTITY nmk_opticals_preflight < "nmk-backend/src/main/resources/db/fresh-install/003-sql-owned-feature-tables.sql"'
cmd /c 'mysql -h <host> -P <port> -u <username> -p --ssl-mode=VERIFY_IDENTITY nmk_opticals_preflight < "nmk-backend/src/main/resources/db/fresh-install/004-final-state-deltas-tidb.sql"'
```

If any file fails, stop immediately and report the exact SQL error. Do not continue with later files and do not run anything against `nmk_opticals`. The scripts are not transactional as a whole; a failed run may leave partial objects in the disposable database.

After all four files succeed, inspect the schema:

```sql
SELECT COUNT(*) AS table_count
FROM information_schema.tables
WHERE table_schema = 'nmk_opticals_preflight'
  AND table_type = 'BASE TABLE';

SHOW CREATE TABLE pos_shifts;
SHOW CREATE TABLE admin_audit_events;
SELECT * FROM admin_audit_chain_state;
SELECT * FROM appointment_booking_lock;
SELECT * FROM customer_identity_sequence;
```

Expected table count is 74. Also verify there are no business/demo rows in business tables. Only the explicitly documented system singleton rows and audit-chain sentinel should exist.

Then run `005-tidb-runtime-privileges.sql` only after replacing its password placeholder and qualifying the account name with the TiDB cluster prefix (for this cluster: `g6v92PkhnrfLjNH.nmk_app`). The production grant script has been executed; its `SHOW GRANTS` output returned 75 permission rows.

The schema/grant installation gate is complete for `nmk_opticals`. Do not replay any of the four schema files or the grant script. Next gate: configure Render with the restricted account and verify production-profile startup plus `/actuator/health/readiness` before deploying the frontend.

## Important execution rules

- Do not run against `nmk_pos_manual_test`, an existing business database, or any database containing data to preserve.
- Do not replay historical Flyway migrations V25–V58 on top of this final-state baseline.
- Do not run the MySQL `004-final-state-deltas.sql` on TiDB.
- Do not use the cluster owner/root account as the Render runtime database account.
- Never paste database passwords, CA private material, or other secrets into chat or commit them to Git.
