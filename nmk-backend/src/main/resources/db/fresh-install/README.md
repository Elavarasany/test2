# NMK Opticals fresh-install schema package — TiDB Cloud Starter

**Status: preflight candidate; NOT yet approved for production.** This is a synthesized clean-install baseline for the user's TiDB Cloud Starter MySQL-compatible cluster. It must be rehearsed against an empty disposable database before importing into `nmk_opticals`.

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
- The full four-file DDL import, all 74-table inventory, constraints/FKs/indexes, runtime grants, production-profile Hibernate validation, and application integration tests have NOT yet been executed against TiDB.
- Do not assume MySQL CI results establish TiDB compatibility.

## Preflight execution — disposable database only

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

Then run `005-tidb-runtime-privileges.sql` only after replacing its password placeholder. Test with the `nmk_app` account that ordinary application DML works, SELECT/INSERT on `admin_audit_events` works, and UPDATE/DELETE on `admin_audit_events` are denied.

Only after the disposable schema, privilege tests, TiDB production-profile Hibernate validation, and backend integration tests pass should the same four schema files be applied to the empty `nmk_opticals` database, followed by the runtime grants. Do not deploy the backend before that gate passes.

## Important execution rules

- Do not run against `nmk_pos_manual_test`, an existing business database, or any database containing data to preserve.
- Do not replay historical Flyway migrations V25–V58 on top of this final-state baseline.
- Do not run the MySQL `004-final-state-deltas.sql` on TiDB.
- Do not use the cluster owner/root account as the Render runtime database account.
- Never paste database passwords, CA private material, or other secrets into chat or commit them to Git.
