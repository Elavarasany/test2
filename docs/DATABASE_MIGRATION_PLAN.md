# Database Schema Migration Plan

## Status

Planning/runbook only. This change does not enable Flyway in production, execute SQL, or alter any database.

## Current repository state

- The backend includes Flyway dependencies and the MySQL Flyway module.
- `application.properties` disables Flyway and sets Hibernate `ddl-auto=validate`.
- `application-prod.properties` also disables Flyway and uses `ddl-auto=validate`. Production schema changes are therefore currently applied outside application startup.
- `application-local.properties` enables Flyway with:
  - location: `classpath:db/migration`
  - baseline version: `24`
  - `baseline-on-migrate=true`
  - `validate-on-migrate=true`
  - Hibernate `ddl-auto=update`
- Versioned Flyway scripts currently present are V25, V26, V27, and V29 through V38. V28 is absent; Flyway permits version gaps, so do not invent a V28 just to fill the number.
- A separate `db/manual` directory contains numbered manual scripts through 040 plus two unnumbered Razorpay webhook scripts. There are two distinct files numbered 017. These scripts are historical operational artifacts, not a safe automatically replayable migration stream.

## Main risks

1. The production schema may not match the schema implied by the current entity mappings or by replaying V25–V38. Turning on Flyway without inspecting the actual production schema can fail startup or alter business data.
2. Local `ddl-auto=update` allows Hibernate to make schema changes that are not represented by migration files. This undermines reproducibility.
3. The manual scripts and Flyway scripts overlap in purpose and numbering. Treating both folders as one ordered sequence would be unsafe.
4. Several migrations perform MySQL DDL and data backfills. MySQL DDL is not reliably rollbackable as one transaction; a failed migration may leave partial schema changes.
5. Migration V37 backfills persistent customer identities from historical phone numbers. Its result is data-dependent and must be validated against a production-like copy before any production adoption.

## Target policy

- Flyway becomes the sole owner of schema changes.
- Hibernate uses `validate` in local, test, staging, and production profiles. Do not use `update`, `create`, or `create-drop` against shared or production databases.
- Every new schema change is a new forward-only Flyway migration under `src/main/resources/db/migration`, with the next unused version and a descriptive name.
- Never edit a migration that has been applied to any shared environment. Correct mistakes with a new migration.
- Keep old manual SQL files for historical traceability during transition. Do not execute them automatically or delete them as part of the initial cutover.
- Do not use Flyway `clean` in any environment; keep `spring.flyway.clean-disabled=true`.
- Production startup should fail if the schema is behind or incompatible; do not mask that with Hibernate auto-update.

## Required adoption sequence

### 1. Establish the authoritative schema

Before changing production migration settings:

1. Identify the actual production database and environment owner.
2. Take a consistent database backup and verify that it can be restored to a separate database.
3. Capture a schema-only dump from the production database, including tables, indexes, foreign keys, check constraints, triggers, and relevant database defaults.
4. Record the database engine/version, SQL mode, character sets, and collations.
5. Do not collect or commit database credentials or customer data in this repository.

No production schema dump or verified restore evidence was available during this repository review. Therefore the production baseline cannot yet be certified.

### 2. Reconcile existing changes

1. Compare the production schema with the expected schema from the current JPA entities and the effects of V25–V38.
2. For every Flyway version, determine whether it is already present in production and whether its effects match exactly.
3. Inspect the manual scripts individually and map each script to the schema objects it creates or changes. Resolve the duplicate 017 filenames in the documentation/inventory; do not rename already-used migration files casually.
4. Identify partially applied scripts and drift. Resolve drift with reviewed forward migrations or a separately approved repair procedure.
5. Pay special attention to V32–V38 (wallet, WhatsApp outbox, POS totals, online checkout idempotency, customer identity backfill), because they add business-critical tables, constraints, or data.

### 3. Choose and verify the Flyway baseline

- The local profile currently assumes a baseline at version 24. That is a local compatibility assumption, not proof that production is at version 24.
- Choose the production baseline only after the schema comparison. If production is genuinely equivalent to the pre-V25 schema, version 24 may be appropriate; otherwise define a baseline that accurately represents the verified production state.
- Do not rely on `baseline-on-migrate=true` as a substitute for schema inspection. Prefer an explicit, reviewed baseline operation during the controlled cutover.
- Ensure that the Flyway schema history records exactly which migrations were applied or intentionally baselined. Never mark an unapplied migration as successful merely to bypass a failure.

### 4. Test before production

1. Restore a recent production backup into an isolated MySQL staging database.
2. Run Flyway validation and migration against that restored copy using the proposed baseline and configuration.
3. Verify row counts and critical invariants before and after migration, including POS sales/totals, inventory quantities, customer wallet balances/transactions, orders, payment/refund records, WhatsApp outbox rows, and customer identity mappings.
4. Run the backend test suite and MySQL integration tests against the migrated schema.
5. Start the application with Hibernate `ddl-auto=validate`; confirm there are no missing or mismatched columns, indexes, or constraints.
6. Test the restore procedure and document expected downtime/locking for large tables.

### 5. Cut over

Only after the above checks pass:

1. Schedule a maintenance window and stop writes or use an explicitly tested online migration approach.
2. Take and verify a fresh backup.
3. Apply the approved baseline and pending Flyway migrations.
4. Start the application with Flyway enabled and Hibernate validation only.
5. Run smoke tests for admin login, product/inventory operations, POS checkout, payments/refunds, customer wallet, online checkout, and WhatsApp outbox processing.
6. Monitor application errors and database health. Keep the pre-migration backup until the post-cutover verification period ends.

## Migration author checklist

For each future migration:

- Use the next unused Flyway version; never reuse a version.
- Include only the intended schema/data change and document assumptions.
- Make data transformations deterministic and safe for existing rows.
- Consider nullability, defaults, foreign keys, indexes, check constraints, collation, and MySQL version compatibility.
- For large tables, estimate locks and execution time.
- Provide a verification query or test for important data changes.
- Test both migration from the previous schema and application startup against the migrated schema.
- Prefer additive/expand-and-contract changes for fields used by old and new application versions.
- Provide a forward-fix plan; do not assume a SQL rollback is possible.
- Never include credentials, production dumps, or customer records in migration files.

## Immediate repository follow-up

1. In a separate code change, change the local profile from Hibernate `update` to `validate` only after the local database can be rebuilt/migrated reproducibly.
2. Add a MySQL migration integration test that starts from a known baseline and applies every Flyway migration.
3. Add schema-drift checks to CI and ensure the CI MySQL version matches the supported production MySQL version.
4. Inventory and classify all manual SQL scripts before any production Flyway enablement.
5. Keep Flyway disabled in production until a production schema snapshot has been reviewed and the baseline/cutover has passed on a restored copy.

## Explicit non-actions in this PR

- No Flyway enablement in production.
- No schema changes or SQL execution.
- No baseline repair or Flyway history-table edits.
- No changes to Hibernate DDL mode.
- No deletion or renumbering of historical manual scripts.
