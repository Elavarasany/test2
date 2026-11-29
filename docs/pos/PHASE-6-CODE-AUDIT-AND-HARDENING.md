# NMK Opticals Backend — Code Audit and Hardening Report

**Date:** 2026-11-29  
**Repository:** `Elavarasany/test2`  
**Audited base:** `main` at `194580025c172b1d8240a07056d64c1a78016a43`  
**Working branch:** `audit/backend-schema-and-safety-fixes`  
**Pull request:** #2 — reviewed for merge into `main`; production deployment remains gated

## 1. Scope inspected

The repository tree contains 430 tracked files, including:

- 274 Java files under the backend main source tree
- 45 files in the entity package (44 mapped JPA entities; `Customer.java` is an empty, unmapped class)
- 43 repositories
- 45 services
- 30 controllers
- 94 DTOs
- 76 test source files
- 28 manual SQL scripts
- 1 Flyway migration

The review covered all entity source files and the central authentication, authorization, inventory, online checkout/reservation, POS shift/checkout/return/exchange, stock-count, procurement, prescription-storage and Razorpay webhook/payment paths. This is a repository-source review; it is not proof of parity with a running MySQL database.

## 2. Changes made on the audit branch

### 2.1 Enforce manager location assignments

The security configuration restricts inventory and procurement routes to administrators and managers, but role checks alone did not enforce the manager's assigned location.

Fixed in:

- `InventoryController`: low-stock, movement-history, reorder-level, stock-adjustment and stock-receipt endpoints now check the authenticated staff member's location assignment.
- `StockCountController`: current/session reads, count start, line entry, submit, post and cancel now check the session/location assignment. The check occurs before consuming one-time approval tokens.
- `ProcurementController`: cost reports and purchase-order-specific operations now check the purchase order/location assignment. Manager purchase-order history is filtered to assigned locations. The location check occurs before consuming one-time approval tokens.

Administrators retain the existing global access behavior. The existing `AdminLocationAccessService` remains the source of assignment decisions.

### 2.2 Remove duplicate JPA uniqueness declarations

- `AdminActionAuthorization.tokenHash` had both `@Column(unique = true)` and a named table-level unique constraint.
- `RazorpayWebhookEvent.eventId` had the same duplication.

Removed the field-level duplicate declarations and retained the named table-level constraints. This preserves uniqueness semantics and avoids Hibernate schema-generation producing redundant unique indexes. No database DDL was performed.

### 2.3 Regression tests added

- `InventoryControllerLocationAuthorizationTest`
- `StockCountControllerLocationAuthorizationTest`

These verify that an unassigned manager is denied and that a denied stock-count action does not consume its one-time authorization.

## 3. Database migration findings — do not run scripts blindly

The repository contains many numbered manual SQL scripts but only one Flyway migration (`V25__make_legacy_register_name_nullable.sql`).

Important conflicts and gaps identified in the manual migration set:

1. There are two different scripts numbered `017`.
2. Script `002` already creates `stock_movements.actor_admin_id`, while script `023` attempts to add that column/index/foreign key again. Sequential execution can fail.
3. Script `016` creates the admin audit-chain tables/triggers. Existing audit rows require a reviewed backfill/verification if the chain columns are not already present; `CREATE TABLE IF NOT EXISTS` does not reconcile an existing table.
4. Script `018` creates `api_rate_limit_buckets`. The inspected local database table inventory did not contain that table. The production profile enables rate limiting; if the table is absent, the rate-limited routes fail closed with HTTP 503.
5. Script `024` adds the inventory-location stock-count lock field. Verify the actual column before considering any application startup or DDL.
6. Script `025` and Flyway `V25` implement the same legacy `pos_registers.register_name` nullability correction. Do not run both manually and through Flyway as separate migration steps.
7. Local Flyway baseline version 24 assumes the schema already represents all changes through version 24. The manual scripts are not Flyway migrations, so this assumption must be proven against the actual database before using that baseline.

Hibernate `ddl-auto=update` can update JPA-mapped tables; it does not create or reconcile manual-only tables and triggers. It is not a replacement for a reviewed migration history.

## 4. JPA-generated schema verification and remaining live-schema gate

The backend MySQL 8.4 integration-test profile uses `spring.jpa.hibernate.ddl-auto=create-drop` with Flyway disabled. This causes Hibernate to create the mapped tables from the JPA entity metadata in an isolated disposable MySQL test database before the integration tests run. The latest Backend CI run on this branch head passed. This verifies that the mapped entity model can generate a schema on the tested MySQL version and that the integration suite passes against that generated schema.

This is not a comparison against the existing Aiven database. A schema-only export from the exact Aiven database is still required before claiming live schema parity. Without it, this audit cannot prove that every existing table has matching column types, nullability, defaults, indexes, foreign keys, triggers or row compatibility. Do not run production DDL, change the production Hibernate mode, or deploy schema-dependent changes until that comparison and a restore-tested staging rehearsal are complete.

After receiving the export, compare it against:

- All 44 mapped entities
- Repository queries, including native SQL and JPQL
- Manual SQL scripts and the V25 Flyway migration
- Production/local/test application profiles

Also review the intended location policy for supplier accounts and supplier bills. Supplier-account records can be global, while cash payments are tied to a location-scoped POS shift; confirm whether non-cash supplier payments and bills linked to a purchase order should also be restricted to the manager's assigned locations.

## 5. Validation status

- JPA entity-generated schema creation and the integration suite run against isolated MySQL 8.4 passed in Backend CI for branch head `6b8c686786211b19646a56cc7acc8b8bb001542e` (run `46249654026`).
- The preceding code-validation run on `82231ab2d3dbe59138a0e319b16e4cb618b02786` also passed (run `46249532649`).
- Maven suite reported: 456 tests, 0 failures, 0 errors.
- No Aiven or other production database was changed.
- No SQL migration was executed.
- The code and tests may be merged into `main` as the latest reviewed backend source baseline. This merge does not authorize deployment or production schema changes.
- Live Aiven schema parity remains unverified until its schema-only export is compared with all JPA entities, repository SQL, manual scripts and Flyway migrations.
