# NMK Opticals — Oracle MySQL HeatWave + Render + Vercel deployment plan

**Status: NOT READY FOR PRODUCTION DEPLOYMENT.** This is the current implementation and verification plan, not permission to provision services, run production SQL, or deploy.

## 1. Agreed scope
- Frontend: Vercel.
- Backend: Render Docker web service, Java 27.
- Database: Oracle OCI MySQL HeatWave Always Free, targeting MySQL 9.7 LTS (selected; not provisioned).
- Start with provider HTTPS subdomains; no custom domain has been selected.
- Use a completely fresh production database. Do not copy local/test customers, orders, sales, payments, suppliers, products, or stock.
- Initial data is limited to the owner administrator. Create the first store location and its `MAIN` register manually through the admin UI after login, before enabling online checkout. Products, suppliers, variants, and opening stock are entered and reconciled manually later.
- Oracle Always Free advertises 50 GB database storage and 50 GB backup storage. Its free DB system is 1 ECPU / 8 GiB RAM, one standalone node, with one-day automatic backup retention; no HA, read replicas, manual backups, PITR, SLA or Oracle Support. No service has been provisioned and no production database has been accessed.

## 2. Verified backend behavior
- The production profile requires SPRING_DATASOURCE_URL, SPRING_DATASOURCE_USERNAME, SPRING_DATASOURCE_PASSWORD, APP_PUBLIC_URL, INVENTORY_CHECKOUT_LOCATION_CODE, IMAGEKIT_URL_ENDPOINT, IMAGEKIT_PRIVATE_KEY, and APP_CORS_ALLOWED_ORIGINS.
- The base application configuration also requires JWT_SECRET and the three Razorpay values: RAZORPAY_KEY_ID, RAZORPAY_KEY_SECRET, and RAZORPAY_WEBHOOK_SECRET.
- Production uses Hibernate validate and disables Flyway. The running service will not create or migrate a fresh schema.
- AdminDataInitializer creates the initial admin only when both bootstrap variables are present and that username does not already exist. Passwords are BCrypt-encoded. The production profile now refuses to start a fresh database with no admin if bootstrap credentials are missing, and requires a bootstrap password of at least 16 characters. Remove ADMIN_BOOTSTRAP_USERNAME and ADMIN_BOOTSTRAP_PASSWORD immediately after verifying the first login.
- website-images.bootstrap.enabled=false in the production profile, so demo placeholder website-image records are not seeded.
- Prescription uploads use ImageKit, not Cloudinary. The backend validates JPG/PNG/WEBP/PDF signatures, limits files to 5 MB, uploads private assets, verifies the returned asset metadata with an HMAC proof, and generates a signed five-minute download URL.

## 2A. Render-to-OCI database connectivity (must be validated before provisioning)

OCI MySQL HeatWave DB system endpoints are private and are not directly reachable from Render over the public internet. Oracle documents a VPN, Bastion, compute instance, or Network Load Balancer as the supported access path. Do not put the MySQL DB system itself on a public subnet or open port 3306 broadly.

**Preferred cost-conscious design to rehearse:**
1. Keep MySQL in a private OCI subnet.
2. Place an OCI Flexible Network Load Balancer in a public subnet with a TCP listener on port 3306 and the DB private endpoint as its backend. The NLB is a Layer-4 pass-through service; enable source/destination preservation.
3. Assign a reserved public IPv4 address to the NLB. OCI documents the Flexible Network Load Balancer as no-cost and Always Free eligible.
4. Restrict NLB and database ingress to the Render service's region-specific outbound CIDR ranges, and only TCP 3306. Render's default ranges are shared with other services in that region, not exclusive to NMK.
5. Keep TLS enabled and validate the server certificate. MySQL Connector/J `sslMode=VERIFY_IDENTITY` checks the JDBC URL hostname against the certificate identity. A TCP NLB does not terminate TLS or change the MySQL server certificate. Therefore, pointing the JDBC URL at the NLB hostname/IP will normally fail hostname verification unless that exact name is in the DB certificate. A local DNS/hosts override can preserve the DB hostname while routing to the NLB IP, but Render must provide a supported way to install that resolver mapping; do not assume it can be changed in a normal web-service container. Prove the full JDBC handshake from Render before selecting this design. Do not downgrade to `VERIFY_CA` or `REQUIRED` just to make the connection work.
6. If direct NLB pass-through cannot preserve hostname verification, evaluate a small OCI Always Free compute VM running ProxySQL as a MySQL-aware TLS gateway: Render verifies a custom gateway certificate with `VERIFY_IDENTITY`; ProxySQL separately verifies the Oracle DB certificate and connects over TLS to the private DB endpoint. This introduces another public-facing component, a single point of failure, patching, hardening and monitoring work. Verify ProxySQL's TLS behavior with the actual OCI MySQL server before using it. Do not implement a generic TCP TLS terminator; MySQL's TLS negotiation is part of its protocol handshake.
7. Use a dedicated restricted MySQL runtime account, strong credentials, connection limits, and no schema-admin account in the application.

Render offers dedicated outbound IP sets for Pro workspaces and higher, at an additional USD $100/month per set. That gives an exclusive source IP set for OCI allowlisting, but it is not a zero-cost option. Shared regional CIDRs can be used for an initial cost-conscious design only with the compensating controls above. If the NLB + hostname-verification test fails, stop and compare an OCI-hosted TCP proxy with its own verified TLS endpoint or moving the backend into OCI; do not provision the production database until one path is proven.

Oracle's own guidance warns that exposing a DB system through a public NLB is a security risk and recommends VPN connectivity. Oracle's MySQL service documentation describes the public-NLB pattern but requires strict IP allowlisting and in-transit encryption. MySQL Connector/J documentation confirms that VERIFY_IDENTITY checks the hostname in the JDBC URL against the certificate. These constraints make the hostname/TLS handshake a hard approval gate, not a detail to solve after provisioning. This networking design is still a proposal. No VCN, NLB, VM, tunnel, database, or Render service has been created.

## 2B. Backup, recovery, and data-loss controls (Always Free is a hard limitation)

Oracle's current Always Free DB system configuration is fixed: 50 GiB data storage, automatic backups enabled, one-day retention, no configurable backup window, no PITR, and no manual backup creation. This is not equivalent to a production managed-database recovery plan. A daily backup implies a worst-case recovery point gap approaching 24 hours; Oracle's own PITR documentation says PITR is not supported for Always Free. Treat the actual RPO as **up to one day**, not zero data loss. Do not promise an RTO until a restore has been timed.

**Mandatory external backup layer before live sales data:**
1. Create a scheduled logical backup at least daily using MySQL Shell dump utilities (preferred for MySQL-aware consistent dumps) or a tested mysqldump equivalent. Include the application schema, routines/triggers where applicable, and schema metadata; exclude secrets and do not include MySQL system schemas. Use a dedicated read-only backup account with only required SELECT/SHOW VIEW/TRIGGER/LOCK TABLES privileges as appropriate to the selected dump method.
2. Encrypt backup artifacts before they leave the backup process. Store them outside the database system and outside the Render ephemeral filesystem. Use OCI Object Storage with a separately controlled IAM identity and bucket; enable object versioning/retention controls only after confirming the bucket's cost and policy behavior. Keep a second independent copy outside the same OCI tenancy if the business needs resilience to tenancy/account loss.
3. Keep at least 7 daily restore points plus 4 weekly restore points as the initial policy. This is a proposed operational policy, not an Always Free feature. Verify storage, request, and egress costs before enabling it.
4. Alert on missed backup jobs, failed dumps, upload failures, checksum mismatches, and backup age exceeding 26 hours. A backup job must fail closed: never mark a partial dump as successful.
5. Preserve schema version/commit SHA, MySQL version, dump tool version, backup timestamp, row counts for key business tables, and SHA-256 checksum in a manifest alongside each artifact. Do not store database passwords in the manifest or repository.
6. Perform a restore rehearsal into a separate disposable MySQL instance before accepting the first production sale, then repeat at least quarterly and after schema changes. Verify the restored app boots with Hibernate validation and compare row counts plus critical invariants (sales totals, payments, inventory ledger/balances, customer balances/wallets, supplier bills/payments, prescriptions, refunds, eye-test history, and audit-chain verification).
7. Define a documented recovery sequence: stop POS/online writes, identify last verified backup, provision replacement MySQL, restore schema and data, validate audit chain and financial/inventory invariants, update backend connection configuration, restart backend, test a controlled read/write transaction, then re-open sales. Never restore over the only surviving copy.

**Oracle backup export feature requires separate eligibility/cost verification.** Oracle announced an export-backup capability in January 2026 that exports an active DB system backup to an Object Storage bucket. The release note does not establish that this capability is available for Always Free systems or that it removes the one-day retention/PITR restrictions. Verify feature eligibility and cost in the actual tenancy before relying on it. Do not treat the marketing allowance of 50 GB backup storage as an independently restorable, long-retention backup plan.

**Operational decision:** if daily logical dumps cannot be automated, independently stored, monitored, and restored successfully, Oracle Always Free is not acceptable for live retail transactions. Upgrade to a paid database tier with configurable retention/PITR/HA or select another managed database with an adequate recovery contract. No backup job, bucket, DB system, or recovery infrastructure has been created.

## 3. Why the current SQL is not a fresh-database installer
The repository has two different schema mechanisms:
1. Versioned Flyway scripts V25 through V58 (33 files; V28 is absent). These are compatibility migrations for an existing schema, not a complete empty-database baseline.
2. A manual SQL directory containing numbered scripts and special webhook scripts. Production does not execute these automatically.

The current runbook's Path A starts by altering pre-existing products, customer_orders, and order_items tables. Path B is a narrowly defined reconciliation for one partially migrated staging schema. Neither is a clean Oracle MySQL bootstrap path.

Do not run every manual script in numeric order. Several files are alternatives or repair scripts, there are duplicate numeric prefixes (017 and 028), and some scripts assume columns or tables created by Hibernate or earlier SQL. For example:
- The Admin entity already maps role, enabled, and admin_location_assignments; blindly applying manual 006 or the corresponding table script after Hibernate schema creation can duplicate schema objects.
- Inventory, POS, audit, supplier, and webhook entities overlap with objects created by manual SQL.
- 032 and 038 are repair paths for partially applied direct-procurement schema, not first-install migrations.
- 023 and 024 explicitly warn that their columns may already exist in a fresh schema or after earlier scripts.
- 016 creates the audit tables and MySQL triggers; it is not TiDB-compatible as written.

### Required fresh-schema work before creating the production MySQL database
1. Generate a schema snapshot from the exact current JPA entity mappings on a disposable database using the exact Java 27/Spring Boot dependency set.
2. Compare that snapshot against all current manual SQL and versioned migrations.
3. Produce one ordered, versioned fresh-install baseline that creates every required JPA table/column plus SQL-only tables, indexes, constraints, and seed rows exactly once.
4. Separate schema creation from business-data initialization. The only initial business rows should be the approved administrator and store configuration; no product, supplier, customer, sales, or stock rows.
5. Preserve the MySQL audit-chain UPDATE/DELETE protection triggers and verify their enforcement.
6. Execute the complete baseline on disposable MySQL 9.7 (Oracle's current default for new HeatWave DB systems) and MySQL 8.4 regression instances. CI now runs both versions; the exact OCI service version must still be checked at provisioning. Then start the app with SPRING_PROFILES_ACTIVE=prod and verify Hibernate validation, startup, login, health, and critical database-backed flows.
7. Run the MySQL 8.4 and 9.7 integration/concurrency suites and add any missing fresh-install/provider-specific tests. CI success alone is not a substitute for rehearsal against the exact managed MySQL service.

Until those steps pass, do not point Render at an empty production database.

## 3A. Current JPA entity-to-table inventory (main branch audit)

The backend currently contains 49 JPA entity classes. The following explicit table mappings were inspected from the entity source; this list is an inventory aid, not executable DDL and not proof that every table is created solely by Hibernate.

| Area | Explicitly mapped tables |
|---|---|
| Identity and administration | `admins`, `admin_action_authorizations`, `admin_audit_chain_state`, `admin_audit_events`, `admin_location_assignments` (many-to-many join table), `customer_identity_registry`, `customer_identity_sequence` |
| Customers and appointments | `customers`, `appointments` |
| Catalogue and inventory | `products`, `product_variants`, `inventory_locations`, `inventory_balances`, `stock_movements`, `stock_count_sessions`, `stock_count_lines` |
| Online orders and payment integration | `customer_orders`, `order_items`, `order_refunds`, `online_order_whatsapp_outbox`, `razorpay_webhook_events`, `razorpay_webhook_review_actions`, `razorpay_disputes`, `razorpay_settlements`, `razorpay_settlement_entries` |
| POS | `pos_sales`, `pos_sale_items`, `pos_payments`, `pos_refund_payments`, `pos_registers`, `pos_shifts`, `pos_cash_movements`, `pos_returns`, `pos_return_items`, `pos_exchanges`, `pos_exchange_credit_settlements` |
| Procurement | `suppliers`, `purchase_orders`, `purchase_order_items`, `goods_receipts`, `goods_receipt_items`, `supplier_bills`, `supplier_bill_credit_notes`, `supplier_bill_landed_cost_allocations`, `supplier_payments`, `supplier_returns`, `supplier_return_items` |
| Website content | `marketing_banners`, `offer_bars`, `website_images` |

Additional tables are created or extended by SQL migrations/manual scripts, including rate-limit buckets, notification/push-subscription structures, prescription-order and delivery-tracking structures, wastage controls, and operating expenses. They must be inventoried from every SQL script and runtime query before a baseline can be considered complete.

Important: entity annotations alone do not provide the full schema. Implicit column names, inherited fields, enum/JSON mappings, relationship join columns, indexes, unique constraints, native queries, and SQL-only objects still require reconciliation. Do not derive a production installer from this table list alone.

## 3B. Fresh-install blockers confirmed from current configuration and SQL

These are concrete reasons the production database must not be created by simply enabling the existing Flyway migrations:

1. **The existing Flyway history is not a fresh-install chain.** The local profile sets `baseline-on-migrate=true` and `baseline-version=24`; the first checked-in migration is V25. That is designed to advance a pre-existing schema already at the legacy baseline, not to construct the pre-V24 tables on an empty database.
2. **Production intentionally creates no schema.** The base and production profiles disable Flyway; production sets Hibernate `ddl-auto=validate`. An empty managed MySQL database will therefore not be initialized by starting the service.
3. **JPA alone is not the complete application schema.** The 49 entity classes cover mapped tables, but migration-only tables and columns are also used by application features. The manual SQL directory includes additional repairs and alternative/conditional scripts; it is not a safe ordered installer.
4. **Audit-chain triggers are required in the MySQL baseline.** Manual SQL 016 installs UPDATE/DELETE rejection triggers for the admin audit chain. The JPA export excludes triggers, so the fresh MySQL installer must create them explicitly and prove that protected audit rows cannot be updated or deleted by the application database user.
5. **Rate limiting has a hard schema prerequisite.** Production enables database-backed rate limiting by default, while its bucket table is created by manual SQL 018. The fresh MySQL baseline must include the table and verify its CHECK constraint.
6. **Some migrations contain data transformations.** V56 backfills delivered prescription sales into delivery tracking. It should be reviewed as a migration with an empty-database no-op expectation and a populated-upgrade test; do not treat it as a substitute for creating the prerequisite tables.
7. **MySQL CHECK enforcement is a deployment gate.** Several scripts rely on CHECK constraints for amounts, quantities, statuses, and singleton rows. Verify the selected MySQL server version enforces representative invalid writes and does not silently omit required constraints.

### Required next engineering step: authoritative Hibernate schema export

Generate the JPA DDL from the exact current source, Java 27, Spring Boot/Hibernate dependency versions, and mapping annotations using an isolated disposable MySQL-compatible scratch database or Hibernate schema-generation output. Never point schema-generation/create mode at the local manual-test database or any production database.

Then reconcile that generated DDL against:
- every Flyway migration V25–V58 (including the missing V28 version and all dependencies);
- all manual SQL files, classifying each as required fresh-install DDL, upgrade-only repair, historical alternative, data backfill, or obsolete;
- SQL-only tables and columns referenced by JDBC/native queries, scheduled jobs, and services;
- foreign keys, indexes, unique constraints, check constraints, and TiDB unsupported features.

Only after reconciliation should a single versioned fresh-install baseline be authored. Test it from empty disposable MySQL 9.7 and 8.4 databases, start the backend with the production profile and Hibernate validation, then run application integration/concurrency tests against the exact intended Oracle service version.

## 4. TiDB comparison notes (not selected; Oracle MySQL HeatWave is the production target)
TiDB supports the MySQL protocol and much of MySQL 5.7/8.0 syntax, but it is not a drop-in MySQL 8.4 server.
- TiDB does not support triggers, stored procedures, events, or user-defined functions. The current 016-create-tamper-evident-admin-audit-chain.sql creates update/delete triggers and will fail. Replace that part with a documented TiDB-compatible control; do not silently skip it and claim database-enforced immutability.
- TiDB supports CHECK constraints, but its documentation warns that adding a CHECK constraint in the same ALTER TABLE ADD COLUMN operation is unsupported and may result in the CHECK being ignored. Split these into separate DDL operations and verify the constraint metadata and enforcement.
- Test the scripts that use dynamic SQL, DROP CHECK, INFORMATION_SCHEMA.CHECK_CONSTRAINTS, generated columns, and locking/transaction assumptions on the exact TiDB plan. Do not infer support from a successful MySQL test.
- For TiDB Cloud Starter/Essential public connections, TLS is required and the database username includes the cluster-specific prefix. Use certificate and hostname verification (sslMode=VERIFY_IDENTITY) with the Java trust store.
- For TiDB Cloud Dedicated, follow the cluster-specific CA certificate/truststore instructions and use sslMode=VERIFY_IDENTITY; do not weaken verification to REQUIRED merely to make the connection work.
- Configure TiDB's IP access list for the Render service's actual outbound IP range or an approved static-egress arrangement. Confirm the exact plan, region, and networking mode before creating credentials.

References:
- https://docs.pingcap.com/tidbcloud/mysql-compatibility/
- https://docs.pingcap.com/tidbcloud/constraints/
- https://docs.pingcap.com/tidbcloud/secure-connections-to-serverless-clusters/
- https://docs.pingcap.com/tidbcloud/tidb-cloud-tls-connect-to-dedicated/

## 5. Store initialization contract
The database baseline creates schema only; it does not insert location or register rows. The owner logs in using the one-time bootstrap account, then creates the first location through Location Management and creates its register there. Use the agreed location display name `NMK OPTICALS | Avalurpet, Tiruvannamalai` and register code/name `MAIN`. Do this before enabling online checkout.

Set `INVENTORY_CHECKOUT_LOCATION_CODE` to the exact code assigned to that manually created location. Do not assume the code is `MAIN_STORE`, and do not seed competing aliases.

Initial data rules:
- One owner ADMIN account, created through the one-time bootstrap variables.
- The first active store location and its `MAIN` register are created through the admin UI after login.
- No customers, demo orders, POS sales, purchases, suppliers, products, product variants, inventory balances, or opening stock.
- Do not insert opening balances directly with SQL. After product/variant entry and a signed physical count, use the authorized inventory receiving workflow and reconcile the movement ledger.

## 6. Render backend container
A Dockerfile has been added at nmk-backend/Dockerfile.
Render service configuration:
- Repository: Elavarasany/test2.
- Branch: main.
- Runtime: Docker.
- Dockerfile path: nmk-backend/Dockerfile.
- Build context/root directory: repository root (the Dockerfile copies nmk-backend/pom.xml and nmk-backend/src from that context).
- Health check path: /actuator/health (or /actuator/health/readiness after confirming readiness behavior).
- Set SPRING_PROFILES_ACTIVE=prod and the required environment values from nmk-backend/.env.example.
- Render supplies PORT; the application reads it through server.port=${PORT:8080}.
- Do not configure an automatic pre-deploy migration command. Schema migration must remain a separately reviewed and approved operation.

The Dockerfile uses the official Maven Java 27 build image and Eclipse Temurin Java 27 runtime image, and runs the app as a non-root numeric user. The Docker image has not yet been built or run in this environment.
Reference: https://render.com/docs/docker

## 7. Environment checklist
Backend required values:
- SPRING_PROFILES_ACTIVE=prod
- SPRING_DATASOURCE_URL, SPRING_DATASOURCE_USERNAME, SPRING_DATASOURCE_PASSWORD
- JWT_SECRET (at least 32 random bytes; application uses the supplied UTF-8 bytes directly, not Base64-decoded)
- APP_PUBLIC_URL
- APP_CORS_ALLOWED_ORIGINS (exact HTTPS storefront origin)
- INVENTORY_CHECKOUT_LOCATION_CODE
- IMAGEKIT_URL_ENDPOINT, IMAGEKIT_PRIVATE_KEY
- RAZORPAY_KEY_ID, RAZORPAY_KEY_SECRET, RAZORPAY_WEBHOOK_SECRET
- Temporary only: ADMIN_BOOTSTRAP_USERNAME, ADMIN_BOOTSTRAP_PASSWORD

Optional integrations:
- WhatsApp stays disabled until Meta app credentials, webhook verification, incoming-message handling, and end-to-end tests are ready.
- Browser push VAPID variables and monitoring webhook variables can be configured separately.
- Never put Razorpay, JWT, ImageKit, database, or WhatsApp secrets in Vercel VITE_* variables.

Frontend build:
- VITE_API_BASE_URL=https://<render-backend-host>/api
- Configure exact deployed frontend origin in backend APP_CORS_ALLOWED_ORIGINS.
- Rebuild the frontend after changing the Vite API URL.

## 8. Release gates still open
- [ ] Complete and review the fresh managed-MySQL schema baseline.
- [ ] Validate MySQL trigger, CHECK-constraint, foreign-key, and generated-column behavior.
- [ ] Rehearse the complete schema and seed process on a disposable managed MySQL 8.4 instance.
- [ ] Verify production-profile Hibernate validation against that database.
- [ ] Build and run the Docker image; verify /actuator/health.
- [ ] Confirm Render-to-MySQL TLS, network allowlist, connection limits, backups, and a tested restore.
- [ ] Configure live Razorpay credentials/webhook and verify success, failure, abandoned checkout, and reconciliation behavior.
- [ ] Complete WhatsApp incoming customer-message handling; it is not production-ready merely because outgoing bill delivery exists.
- [ ] Complete prescription private-storage verification and browser acceptance.
- [ ] Run the full POS, online checkout, inventory, procurement, returns, reports, permissions, and payment acceptance suite on staging.
- [ ] Obtain explicit owner approval before provisioning or deploying production services.

No database has been created, no SQL has been executed against production, and no service has been deployed.

## 3C. Findings from the 2026-12-17 disposable Hibernate schema export

The uploaded `nmk-jpa-schema-export.sql` was inspected in full. It is a schema-only MySQL 8.0.46 dump of `nmk_schema_export_tmp` containing 50 `CREATE TABLE` statements and no row inserts. The file was emitted as UTF-16LE by Windows PowerShell 5.1 native-command redirection; convert it explicitly before using it as a SQL source file or checking it into a UTF-8 repository.

The 50 exported tables are:
`admin_action_authorizations`, `admin_audit_chain_state`, `admin_audit_events`, `admin_location_assignments`, `admins`, `appointments`, `customer_identity_registry`, `customer_identity_sequence`, `customer_orders`, `customers`, `goods_receipt_items`, `goods_receipts`, `inventory_balances`, `inventory_locations`, `marketing_banners`, `offer_bars`, `online_order_whatsapp_outbox`, `order_items`, `order_refunds`, `pos_cash_movements`, `pos_exchange_credit_settlements`, `pos_exchanges`, `pos_payments`, `pos_refund_payments`, `pos_registers`, `pos_return_items`, `pos_returns`, `pos_sale_items`, `pos_sales`, `pos_shifts`, `product_variants`, `products`, `purchase_order_items`, `purchase_orders`, `razorpay_disputes`, `razorpay_settlement_entries`, `razorpay_settlements`, `razorpay_webhook_events`, `razorpay_webhook_review_actions`, `stock_count_lines`, `stock_count_sessions`, `stock_movements`, `supplier_bill_credit_notes`, `supplier_bill_landed_cost_allocations`, `supplier_bills`, `supplier_payments`, `supplier_return_items`, `supplier_returns`, `suppliers`, and `website_images`.

The export contains three CHECK constraints (inventory balances, marketing banner display order, and stock movement quantities). This count is only what Hibernate generated in this scratch schema; it is not evidence that all application invariants are represented. The dump was created with `--triggers=false`, so it cannot be used to audit trigger definitions.

### SQL-created tables confirmed absent from this JPA export

The following tables are defined by current manual SQL or Flyway migrations but do not appear among the 50 exported tables. They must be added to the fresh-install schema if the corresponding feature remains enabled:

| Table | Source / purpose |
|---|---|
| `api_rate_limit_buckets` | Manual 018; required by the default-enabled database rate limiter |
| `appointment_booking_lock` | Manual 039; serializes eye-test booking/calendar writes |
| `pos_invoice_sequences` | Manual 045; sequential POS invoice numbering |
| `admin_notifications`, `admin_push_subscriptions` | V48; admin notification and browser push |
| `pos_eye_test_appointments` | V49 and V50; POS eye-test visitor history and readings |
| `pos_prescription_orders`, `pos_prescription_order_payments`, `pos_prescription_order_status_history` | V51; prescription-order workflow |
| `pos_delivery_orders`, `pos_sale_payment_idempotency` | V55; delivery tracking and payment idempotency |
| `pos_delivery_order_status_history` | V56; delivery status history |
| `pos_wastage_entries` | V57; inventory wastage control |
| `pos_operating_expenses` | V58; operating expense records |

These are 14 SQL-created tables across the currently inspected scripts/migrations. This is a confirmed minimum, not yet a complete inventory of every SQL-only object: the remaining manual scripts, all migration statements, and runtime JDBC/native SQL still need a systematic pass.

### Export limitations and immediate blockers

- The JPA export is not a deployable baseline. It omits the 14 SQL-created tables above and any SQL-only indexes, constraints, seed/lock rows, and triggers.
- Manual 016 creates MySQL UPDATE/DELETE triggers for `admin_audit_events`. The exported dump intentionally excluded triggers, and TiDB does not support them. The TiDB audit-chain replacement remains an explicit design requirement.
- Manual 018 creates the rate-limit bucket table and CHECK constraint; it must be present before leaving database rate limiting enabled.
- V56 creates delivery status history and performs a historical backfill from delivered prescription orders. A truly fresh install must create the required table without importing legacy business rows; the upgrade backfill must be separated or made a safe empty-database no-op in the fresh-install path.
- The export alone does not confirm the application completed startup; retain the startup log as a separate verification artifact.
- No production SQL, TiDB database, Render service, or Vercel deployment was touched.

Do not copy the dump directly into the fresh installer yet. First reconcile every manual SQL file and every migration against these 50 tables, classify data backfills separately, and verify the resulting DDL on a disposable managed MySQL 8.4 instance of the exact selected plan.

### 3D. Expanded manual-SQL and Flyway reconciliation (main branch)

A further pass inspected all 50 SQL files in `db/manual` (including duplicate numeric prefixes and the two Razorpay webhook helper scripts) and the remaining Flyway migration definitions. The earlier 14-table list in section 3C was a confirmed subset, not the full SQL-only count. Additional tables and overlap hazards found in this pass are recorded below.

#### Additional SQL-created tables absent from the 50-table JPA export

| Table | Source | Classification |
|---|---|---|
| `customer_wallet_accounts`, `customer_wallet_transactions` | V32 | Required feature schema; not JPA-exported |
| `whatsapp_customer_consents`, `whatsapp_bill_outbox` | V33 | Required for outgoing POS WhatsApp consent/outbox; not JPA-exported |
| `appointment_whatsapp_outbox` | V40 | Appointment/eye-test WhatsApp outbox; not JPA-exported |
| `direct_goods_receipts`, `direct_goods_receipt_items` | Manual 026 / repair 032 | Direct procurement workflow; SQL-only |
| `direct_supplier_returns`, `direct_supplier_return_items` | Manual 030 / repair 032 | Direct supplier return workflow; SQL-only |
| `supplier_bill_items` | Manual 041 | Direct-GRN bill item linkage; SQL-only |

Combining these with the 14 tables listed in 3C gives a **currently confirmed minimum of 24 SQL-created tables absent from the JPA export**. This is not a declaration that all 24 are still required by the current product scope; service/controller/repository references and feature flags must be checked before deciding whether any can be excluded. Also inspect SQL-created columns and indexes added to JPA tables; the missing-table count does not capture those.

#### Manual SQL classification

The manual directory is not a linear migration chain. Current file-level classification from inspected DDL and comments:

- **Historical base-schema creators / dependencies:** 002 (variants and inventory), 005 (POS sales), 007 (registers/shifts/cash), 008 (returns/refunds), 009 (stock counts), 010 (procurement). Their objects overlap with the Hibernate export and cannot be replayed after it without reconciling every column and constraint.
- **Legacy existing-schema alteration or staging-only:** 001, 004, 006, 011, 012, 013, 015, 019, 023, 024, 025, 027, 028-align-supplier, 029, 031, 033, 034, 035, 036, 037, 038, 040, 042, 043, 046, plus the Razorpay webhook claim/retry helpers. These alter objects assumed to exist, often with preconditions, and are not safe as an empty-database installer.
- **SQL-only table creators that need reconciliation into a fresh baseline:** 014 (POS exchanges), 016 (audit chain; MySQL triggers incompatible with TiDB), 017 provider refund ledger (but `order_refunds` already appears in the JPA export, so the script would collide unless split into missing columns/table logic), 018 (rate-limit buckets), 020 (Razorpay settlement tables), 021 (dispute ledger), 022 (supplier AP/landed-cost tables overlapping JPA mappings), 026 (direct GRN), 030 (direct supplier returns), 039 (appointment lock and singleton row), 041 (supplier bill items), 044 (webhook review actions), 045 (invoice sequence).
- **Repair/alternative scripts, not first-install steps:** 004 (draft staging reconciliation), 032 (repair for partially applied direct-procurement schema), 038 (constraint repair for one direct-GRN quantity state), and the two distinct 028 scripts (supplier legacy alignment vs direct-GRN quantity model). Do not select by numeric prefix alone.
- **Conditional/idempotent compatibility scripts:** 025 and 040 use metadata checks/dynamic SQL; 039 creates and seeds a singleton lock row. Their semantics must be rewritten/reviewed for the selected TiDB version rather than copied blindly.

This classification is based on DDL intent and comments. It is not yet a proof that each script's objects are unused or required; that requires code-reference analysis and exact entity-column comparison.

#### Flyway V25–V58 reconciliation notes

- V25 and V26 are conditional legacy nullability fixes, not base table creation.
- V27 assumes `pos_sale_items` already exists. This explains the observed fresh-empty-database failure before Hibernate can create the JPA tables.
- V29–V31, V34–V36, V38, V42, V44–V47 alter pre-existing JPA tables/columns or indexes and belong in the schema-definition reconciliation, not as blind post-export replays.
- V32 creates two wallet tables and alters `pos_sales`; V33 creates consent and POS WhatsApp outbox tables; V39 creates online-order WhatsApp outbox and changes order fields; V40 creates appointment WhatsApp outbox and alters appointments. These features are not fully represented by the JPA export.
- V37 creates customer identity registry/sequence tables and backfills public customer IDs into existing orders and POS sales. The export already contains the two tables. Fresh-install should create the tables and sequence seed without importing legacy order/sale identifiers or replaying a populated-database backfill.
- V41/V43 create and seed the appointment booking lock; this overlaps manual 039 and must appear once only.
- V48–V58 create the SQL-only tables and perform the previously noted prescription/delivery/wastage/expense work. V56's legacy backfill must be separated from fresh installation.
- V52–V54 modify prescription-order payments and backfill idempotency/advance totals for existing rows. A fresh baseline should define the final column/constraint shape directly; upgrade backfills remain separate.

#### Critical overlap and data-initialization rules

- Manual 002 and 005–010 create core tables already generated in the JPA export. They are reference sources for required legacy/SQL-specific columns and constraints, not scripts to execute after Hibernate.
- Manual 003 inserts a `MAIN_STORE` location. This conflicts with the agreed requirement to create the first location and register manually in the UI; do not include that insert.
- Manual 007 inserts a `MAIN` register for seeded locations. Do not include that insert either; the user creates the location and `MAIN` register after bootstrap.
- Manual 017 creates `order_refunds`, which is already present in the JPA export, and adds a `customer_orders.refund_status` column. Split and reconcile the missing column instead of replaying the whole script.
- Manual 022 creates supplier bill/payment/landed-cost tables which also appear in the JPA export. Compare exact column definitions and indexes; do not duplicate.
- Manual 039 and Flyway V41/V43 describe the same appointment lock table/seed row. Include one canonical definition and one idempotent seed.
- Manual 032 is explicitly a repair path and cannot substitute for a canonical fresh direct-procurement schema.
- V37, V46, V53, V54, V56 and manual 028/032/038/046 include updates, repairs, or data-dependent transformations. Keep these separate from schema-only fresh installation; preserve only required deterministic system seed rows (for example, lock/sequence singleton rows), not business history.

#### Current decision

The audit is now broad enough to reject the idea of concatenating the 50 manual SQL files or replaying V25–V58 against the 50-table JPA export. The next implementation artifact should be a table/column/constraint matrix that compares (a) the actual export, (b) current JPA mappings, (c) every SQL DDL statement, and (d) runtime JDBC/native SQL references. Only after that matrix is complete can the ordered TiDB fresh baseline be authored safely.

### 3E. Runtime JDBC/native-SQL dependency audit

The next pass traced the main JDBC-backed services against their SQL table references. This matters because Hibernate `ddl-auto=validate` validates mapped entities but does not create or validate every table accessed through `JdbcTemplate`.

#### Confirmed runtime SQL-only dependencies

| Runtime service | Referenced table(s) | Required schema source / status |
|---|---|---|
| `ApiRateLimitService` | `api_rate_limit_buckets` | Manual 018; mandatory while rate limiting is enabled. Uses MySQL `ON DUPLICATE KEY UPDATE` and expiry cleanup. |
| `PosInvoiceNumberService` | `pos_invoice_sequences` | Manual 045; mandatory for POS invoice allocation. Uses insert-on-first-use plus atomic counter update. |
| `DirectGoodsReceiptService` | `direct_goods_receipts`, `direct_goods_receipt_items`, `direct_supplier_returns`, `direct_supplier_return_items`, `supplier_bill_items` | Manual 026/030/041; these are live JDBC workflows, not optional unused SQL files. |
| `DirectSupplierReturnService` | `direct_supplier_returns`, `direct_supplier_return_items`, direct GRN tables | Manual 030; uses row locking and idempotency fingerprint columns. |
| `PosDeliveryOrderService` | `pos_delivery_orders`, `pos_delivery_order_status_history`, `pos_sale_payment_idempotency` | V55 plus V56 table creation; V56's historical backfill must be excluded. Service also probes `information_schema.tables`, so TiDB metadata behavior must be tested. |
| `PosPrescriptionOrderService` | `pos_prescription_orders`, `pos_prescription_order_payments`, `pos_prescription_order_status_history` | V51–V54 final schema; define final shape once, without legacy row backfills. |
| `CustomerIdentityService` | `customer_identity_sequence`, `customer_identity_registry` | V37/V38; schema plus a deterministic singleton sequence row is needed. Do not backfill old customer IDs/orders/sales on a fresh database. |
| `AppointmentWhatsAppService` | `appointment_whatsapp_outbox` | V40 and V44; required for appointment/eye-test WhatsApp status/outbox handling. |
| `OnlineOrderWhatsAppService` | `online_order_whatsapp_outbox` | V39; required for online-order WhatsApp updates. |
| `AdminNotificationService` | `admin_notifications`, `admin_push_subscriptions` | V48; required for in-app notifications and push subscriptions. |
| `PosCheckoutService` | `customer_wallet_accounts`, `customer_wallet_transactions` | V32; wallet balance and transaction ledger are runtime JDBC operations. |

#### JPA-backed entities with additional runtime SQL

- `InventoryService` issues JDBC updates/selects against JPA tables including `pos_sale_items`, `pos_sales`, `order_items`, `customer_orders`, `goods_receipt_items`, `goods_receipts`, `purchase_orders`, `purchase_order_items`, `supplier_bills`, `supplier_bill_landed_cost_allocations`, and direct-GRN tables. Exact column names, indexes, locking and cost-source semantics must match the service SQL, not merely the entity class names.
- `AdminNotificationService` also queries `admins`; that is covered by the JPA export.
- `DirectGoodsReceiptService` queries and joins both SQL-only direct procurement tables and JPA product/supplier/AP tables. Missing any direct-GRN column can break receipt confirmation, inventory posting, returnability, supplier payable reporting, and supplier bill creation.
- `PosDeliveryOrderService` uses `FOR UPDATE`, `information_schema.tables`, window-function queries, `LAST_INSERT_ID()`, and delivery history. These need explicit MySQL SQL compatibility and transaction/concurrency tests.
- `PosPrescriptionOrderService` uses `FOR UPDATE`, `LAST_INSERT_ID()`, and atomic balance updates; the final V52–V54 constraints/columns must match these operations.

#### Additional schema collision / compatibility findings

- Manual 017 `create-admin-location-assignments` creates `admin_location_assignments`, but that table is already in the JPA export. Treat the manual file as a historical reference, not an additional table to install.
- Manual 020 creates `razorpay_settlements` and `razorpay_settlement_entries`; both are already in the JPA export. Do not replay the script over the Hibernate schema. Compare its exact definitions with the entity export.
- Manual 021 creates `razorpay_disputes`, also present in the JPA export.
- Manual 022 creates `supplier_bills`, `supplier_payments`, `supplier_bill_landed_cost_allocations`, and `supplier_bill_credit_notes`; these are in the JPA export. This script is a definition reference, not an installer step.
- Manual 017 provider-refund script creates `order_refunds`, already in the JPA export, and adds `customer_orders.refund_status`. The fresh schema needs the final column if runtime code still uses it, not a duplicate `order_refunds` table.
- V48 notification tables and V49 eye-test table are JDBC/native-SQL owned rather than JPA-exported.
- V51 prescription order tables and V55 delivery tables are also JDBC/native-SQL owned. They must be included even though no JPA entity creates them.
- V57 wastage and V58 operating-expense tables still require reference tracing and exact DDL review before deciding their inclusion in the final baseline.
- The eye-test V49 base definition contains visit-type/status/scheduling fields. The current user-facing feature direction has evolved, so do not simplify/drop columns based only on UI wording until all backend service SQL and deployed API contracts are reconciled.

#### TiDB compatibility gates identified in runtime code

The current JDBC implementation contains MySQL-specific or MySQL-shaped constructs that must be tested on the chosen TiDB tier/version, including:
- `INSERT ... ON DUPLICATE KEY UPDATE` (rate limits, wallets, outboxes, sequence initialization).
- `LAST_INSERT_ID()` after inserts (delivery and prescription flows).
- `FOR UPDATE` row locks (direct GRN, supplier returns, prescription orders, sequence allocation).
- `DATE_ADD`, `NOW()`, `CURRENT_TIMESTAMP`, `LIMIT` deletes, and window functions.
- `information_schema.tables` existence probes.
- DDL constraint syntax and CHECK enforcement; do not infer TiDB enforcement from MySQL export success.
- Manual 016 trigger-based audit-chain immutability remains incompatible with TiDB triggers. A tested application-level append-only design or a different supported database mechanism must replace the trigger assumption before claiming tamper resistance.

#### Matrix coverage / remaining work

This pass confirms the runtime dependencies above but is not yet a complete SQL parser-based inventory of every Java source file. In particular, finish tracing the remaining JDBC-backed services (POS returns/exchanges, procurement/reporting, Razorpay webhook/refund/settlement, inventory, wastage/operating expenses) and compare all referenced columns and indexes against the UTF-16LE JPA export. The canonical baseline must be generated from that reconciled final-state matrix, then tested on a disposable MySQL database and the exact TiDB tier before any production provisioning.

### 3F. Remaining feature-schema and reporting reconciliation

A further pass reviewed POS returns/exchanges, procurement, inventory cost SQL, supplier accounts, reports, Razorpay persistence, and the remaining V32–V58 table definitions.

#### POS returns/exchanges and procurement

- POS returns/exchanges use the JPA repositories/entities for `pos_returns`, `pos_return_items`, `pos_exchanges`, `pos_exchange_credit_settlements`, `pos_refund_payments`, sale/payment records and inventory movements. No separate JDBC-owned return/exchange table was identified in the inspected service classes.
- Procurement's ordinary purchase-order and goods-receipt workflows use the JPA entities/repositories. The separate direct-GRN workflow is JDBC-owned and still requires all four direct-procurement tables plus the bill-item linkage:
  - `direct_goods_receipts`
  - `direct_goods_receipt_items`
  - `direct_supplier_returns`
  - `direct_supplier_return_items`
  - `supplier_bill_items`
- Direct GRN confirmation and return processing use `FOR UPDATE`, idempotency keys/fingerprints, and joins to product, variant, supplier, inventory, bill, and landed-cost tables. The fresh baseline must preserve the exact foreign-key and index relationships in those scripts and runtime SQL.
- Inventory costing reads the standard goods-receipt tables and the direct-GRN tables, then includes `supplier_bill_landed_cost_allocations` and the later direct-GRN item allocation column. The allocation query must be reconciled against both goods-receipt item types; a schema that only creates the original manual 022 allocation table is incomplete.

#### Wastage and operating expenses

- V57 creates `pos_wastage_entries`. It is referenced by the reporting SQL in `PosReportService` and is therefore a live reporting dependency, not an optional dormant migration.
- V58 creates `pos_operating_expenses`. The table is referenced by `PosReportService` and must be included in the fresh schema.
- Both tables have location foreign keys and idempotency keys. Wastage also references products and variants and stores a cost snapshot. Preserve the unique keys and report indexes.
- V57/V58 CHECK constraints express business invariants (reason/category/payment values, positive quantities/amounts, non-negative cost). Managed MySQL CHECK behavior must be verified for the selected server version; add tested application validation for any invariant not enforced by the database.

#### Reporting SQL requires exact columns, not only table existence

The report service uses native JDBC aggregates and joins over:
- `products`, `product_variants`, `inventory_balances`
- `pos_sales`, `pos_sale_items`, `pos_returns`, `pos_return_items`
- `customer_orders`, `order_items`, `order_refunds`, `customers`
- `stock_movements`, `pos_wastage_entries`
- `supplier_bills`, `supplier_payments`, `supplier_bill_credit_notes`, `purchase_orders`, `suppliers`
- `pos_operating_expenses`

The report queries depend on fields such as location IDs, timestamps/dates, quantities, product/variant IDs and names, SKU, line totals, stock deltas, wastage reason/cost, supplier bill tax/discount/charges/paid/credited totals, expense categories/payment mode and expense amount. Exact SELECT expressions and aliases must be compared to the current export and entity column mappings before freezing DDL. A table-name-only checklist is not sufficient.

#### Wallet and WhatsApp final schema details

The final fresh schema must define these V32/V33/V39/V40 objects directly, without replaying their upgrade ALTER statements:
- `customer_wallet_accounts` and `customer_wallet_transactions`; also final `pos_sales.wallet_amount_earned` and `wallet_amount_redeemed` columns.
- `whatsapp_customer_consents` and `whatsapp_bill_outbox`.
- `online_order_whatsapp_outbox`, plus final `customer_orders.whatsapp_opt_in`, `shipped_at`, and widened nullable `tracking_number`.
- `appointment_whatsapp_outbox`, including the V44 `parameter_4` column, plus final `appointments.whatsapp_opt_in`.

Do not copy historical consent, wallet, WhatsApp outbox, or order rows. The tables and their uniqueness/dispatch indexes are schema only on a fresh deployment.

#### Appointment mutex and eye-test schema caution

- V41 and V43 both create/repair `appointment_booking_lock` and seed the singleton `id=1` row. Fresh install needs one table definition and one deterministic seed row, not both migrations.
- The V49 `pos_eye_test_appointments` definition currently includes appointment type, date/time and status columns. User-facing workflow changes do not automatically authorize removing backend columns. Retain the compatible final schema until controller/service/API usage and frontend contracts are deliberately changed and tested together.
- The appointment lock table and row are operational concurrency state, not customer/business history, so the singleton row is an allowed deterministic system seed.

#### Prescription and delivery final-state schema

- Prescription order tables must include V51 base definitions plus final V52–V54 changes. In particular, V53 adds non-null idempotency key/fingerprint with a unique key; V54 changes the amount check to permit delivered orders to retain their advance total while balance due is zero.
- For a fresh database, define the final idempotency columns as NOT NULL from the outset. Do not run V53's synthetic `LEGACY-PRESCRIPTION-<id>` backfill.
- Delivery schema consists of `pos_delivery_orders`, `pos_delivery_order_status_history`, and `pos_sale_payment_idempotency`. V56 creates the history table but also backfills completed legacy delivery records. Fresh install should create the history table directly and omit both V56 INSERT...SELECT statements.
- V55's idempotency table is linked to JPA `pos_sales` and `pos_payments`; preserve both foreign keys. Test duplicate payment submissions and transaction rollback behavior against TiDB.

#### Razorpay and audit ownership

- Refund/dispute/settlement persistence is through the JPA repositories/entities for `order_refunds`, `razorpay_webhook_events`, `razorpay_webhook_review_actions`, `razorpay_disputes`, `razorpay_settlements` and `razorpay_settlement_entries`. The manual SQL files 017/020/021/044 are not additional table creation steps after the JPA export; their DDL remains a comparison source for columns/indexes.
- Audit event and chain-state tables are JPA-mapped. Manual 016's MySQL UPDATE/DELETE triggers are not a valid TiDB implementation. The current Java service's append-only behavior is application-level only unless the database provider supports an independently enforced alternative. Production documentation must not call the chain tamper-proof until that limitation is addressed and tested.

#### Fresh-schema implementation scope now confirmed

The fresh installer must combine:
1. Final JPA-mapped table/column/index/foreign-key definitions.
2. SQL-only runtime-owned tables (rate-limit, invoice sequence, wallet, WhatsApp outboxes/consents, eye-test, prescription orders, delivery, idempotency, notifications, direct procurement, invoice sequence, wastage, operating expenses, and other previously inventoried tables).
3. Required deterministic system rows only (appointment mutex and customer/invoice sequence initial rows, after verifying exact service expectations).
4. Final SQL-only columns added to JPA tables by migrations.
5. TiDB-compatible constraints/indexes and explicit application-side invariants where CHECK/trigger semantics differ.

Exclude all customer/order/sale/payment/stock/supplier/appointment/outbox/wallet history, legacy identity backfills, delivered-order backfills, sample locations/registers, demo products and other business data. Bootstrap only the configured owner admin, then allow location and `MAIN` register creation through the UI as agreed.

#### Remaining gate before authoring executable SQL

The table-level and runtime feature inventory is substantially reconciled, but a reliable installer still requires a mechanical column-by-column comparison of every JPA entity against the uploaded UTF-16LE schema export, and every SQL statement's referenced columns against runtime service queries. This pass has not run a MySQL restore, Maven build, or application integration suite. Do not treat this documentation pass as proof of SQL compatibility or successful deployment.

### 3G. Column-level reconciliation against the uploaded JPA export

The uploaded `nmk-jpa-schema-export(1).sql` was reopened and parsed directly as UTF-16LE (115,874 bytes). It contains exactly 50 `CREATE TABLE` definitions. The repository currently has 49 Java entity classes under `nmk_backend/entity`; the extra JPA-exported table is the admin/location collection table. The export is schema-only and does not include routines or triggers.

#### Final migration columns that are present in the JPA export

The following migration-added columns are already present in the 50-table export and must not be added a second time by a fresh installer:
- `pos_sale_items`: `prescription_type`, `lens_type`, `photochromic`, `prescription_json`, `sale_type`, `lens_details_json`.
- `products`: `website_visible`, `archived_at`, `archive_reason`, `archived_stock_quantity`; `gender` is nullable in the final mapping.
- `pos_sales`: `balance_due`, `discount_reason`, `nmk_customer_id`, `wallet_amount_earned`, `wallet_amount_redeemed`.
- `customer_orders`: checkout idempotency key/fingerprint, public customer ID, refund/payment-creation status, inventory location, reservation expiry/type/stock flag, WhatsApp opt-in, shipment timestamp and tracking fields.
- `customers`: age, gender, profession, address, eye-power profile and additional description.
- `appointments`: `whatsapp_opt_in`.

The export is useful evidence for Hibernate's current mapped columns, but it is not evidence for SQL-only objects, trigger behavior, or all indexes/constraints from the manual migration history.

#### Confirmed SQL-only column/table gaps not represented by the JPA export

- `whatsapp_bill_outbox` is not in the 50-table export. Its final V33/V35 definition must include `invoice_image MEDIUMBLOB NULL` and `invoice_image_content_type VARCHAR(40) NULL` in addition to the outbox fields, uniqueness constraints and dispatch index. Do not mistake `online_order_whatsapp_outbox` in the export for this separate POS invoice outbox.
- `pos_eye_test_appointments` is SQL/JDBC-owned and absent from the export. Its final V49+V50 schema includes `location_id`, visitor identity/contact fields, optional `age`, `gender`, `profession`, `address`, `appointment_type`, `appointment_date`, `appointment_time`, `status`, `examiner`, `power_readings`, `remarks`, `created_by`, and created/updated timestamps, plus the location FK and phone/date and location/date indexes.
- `pos_prescription_order_payments` final shape must include V52's `tendered_amount` and `change_amount`, and payment type must allow `ADVANCE`, `DELIVERY`, and `REFUND`. V53's prescription-order idempotency columns and V54's delivered-order amount check are also part of the final state, not separate upgrade steps.
- The other previously inventoried SQL-only runtime tables remain outside the JPA export, including rate-limit buckets, invoice sequences, wallet and WhatsApp consent/outbox tables, appointment lock/outbox, admin notifications/push subscriptions, delivery/history/payment-idempotency, direct-GRN/direct-return tables, supplier bill items, wastage and operating expenses.

#### Eye-test controller contract: preserve database compatibility

The current `PosEyeTestAppointmentController` is JDBC-backed and writes to `pos_eye_test_appointments`. It currently persists the visitor details, a WALK_IN type, the business date/time, a status value, examiner, serialized power readings and remarks. It verifies the saved row by reading it back; history and detail endpoints query the same table. The serializer hides internal `status`, `created_by`, `location_id`, and `phone_normalized` fields from the API response, but the controller still writes/uses the database fields. Therefore, UI decisions to hide appointment type/status do not make those database columns safe to drop. Keep the compatible schema until the backend contract is intentionally refactored and tested.

#### Deterministic seeds versus generated business data

- `appointment_booking_lock`: create the table and insert its singleton `id=1` row; this is required concurrency infrastructure.
- `customer_identity_sequence`: create the sequence table and insert only its initial singleton row `(id=1, next_value=1)`; do not copy the historical registry or derive a sequence from historical customers/orders.
- `pos_invoice_sequences`: create the table; the service creates the current financial-year row atomically on first use, so no sample invoice row is required.
- `api_rate_limit_buckets`: empty table; it fills from requests.
- Do not insert any eye-test visitor, prescription order, WhatsApp outbox, wallet, or delivery history.

#### Column audit status and unresolved comparison work

This pass confirms the above migration-to-export overlaps and the concrete JDBC-owned column contracts inspected in the eye-test, invoice-sequence, rate-limit, reporting, direct procurement, prescription-order and delivery services. It does not yet constitute a complete machine-generated comparison of every field, index, FK and CHECK expression across all 49 entity classes, every manual SQL repair, and every JDBC statement. In particular, SQL-only columns added to JPA-owned tables and historical alternative/repair scripts still need a canonical final-state matrix before DDL is authored. No local MySQL restore, TiDB execution, Maven build, or application integration test was run in this pass.

### 3H. Full JPA-export census and entity mapping review

The uploaded UTF-16LE schema export was parsed table-by-table rather than relying on the earlier table-name count. Census results:
- 50 `CREATE TABLE` statements.
- 568 declared columns across those tables.
- 49 primary-key declarations (the admin/location assignment table uses a composite key).
- 50 unique-key declarations and 65 ordinary secondary-index declarations.
- 53 named constraint declarations, including foreign-key and CHECK constraints.
- Exactly three CHECK constraints in the export: inventory balance non-negativity/reservation bounds, marketing banner display-order bounds, and stock-movement after-state bounds.
- Repository tree contains 49 Java entity classes under `nmk_backend/entity`.

The 49 entity source files were fetched from the current `main` branch and their `@Table`, explicit `@Column`, and `@JoinColumn` declarations reviewed. This confirms that an annotation-only grep is not a valid full schema diff: many Java fields intentionally rely on Hibernate's implicit physical naming strategy, while IDs, embedded values, enums, collection mappings, generated values, and relationships contribute columns/indexes without a simple explicit `@Column(name=...)` declaration. The DDL export remains the authoritative snapshot of what Hibernate generated in that disposable MySQL schema; entity source is the authoritative mapping intent. Both must be reconciled, not substituted for one another.

#### High-risk mapping details to retain in the canonical matrix

- `admin_location_assignments` is a composite-key join table, not an ordinary entity table with an auto-generated ID.
- `customer_orders` contains the checkout idempotency and reservation state, while `order_items` contains the product/variant snapshot and optical prescription JSON fields.
- `pos_sales`, `pos_sale_items`, `pos_payments`, returns, exchanges, cash movements and shifts are separate transactional aggregates with multiple idempotency/fingerprint and snapshot columns. Preserve their unique indexes and FK delete/update rules exactly.
- `inventory_balances` and `stock_movements` contain the three exported CHECK constraints; do not assume those three checks cover all application-level inventory invariants.
- Supplier bills, credit notes, landed-cost allocations and supplier payments carry direct-GRN references and idempotency metadata. Their optional FKs must be retained even though direct-GRN tables are SQL-only and absent from this JPA export.
- Razorpay settlement/dispute/webhook entities include reconciliation state and raw provider payload columns; the SQL-only schema must not accidentally duplicate those JPA tables.
- `customers` contains both `customer_name` and `name`; do not consolidate or rename based on apparent redundancy without tracing every query and API mapping.
- `appointments` (web booking) and `pos_eye_test_appointments` (walk-in eye-test records) are different data models. Do not merge them.

#### What this census does and does not prove

The export is one MySQL 8.0.46 Hibernate-generated schema snapshot from the disposable `nmk_schema_export_tmp` database. It proves those 50 table definitions and their 568 columns existed in that snapshot. It does not prove that every repository branch has the same schema, that all native SQL columns are represented, or that TiDB accepts the same DDL and semantics. The current pass did not execute `SHOW CREATE TABLE` on TiDB, parse all manual SQL into a normalized AST, or compare every FK action, column type/length/precision/default/nullability/collation against every entity field.

#### Next gate: normalize before generating SQL

Before producing the installer, create a machine-readable final-state manifest with one row per object/column and explicit provenance:
- JPA export (actual type, nullability, default, generated strategy, PK/FK/index).
- Entity mapping (field, Java type, converter/enum, association, naming strategy).
- SQL migration/manual script (introduced/modified object and whether upgrade-only).
- Runtime query (service and referenced column).
- Fresh-install disposition (create, alter, deterministic seed, omit historical backfill).
- TiDB disposition (supported, requires rewrite, or blocked pending test).

The remaining unclosed risks are the exact final columns/indexes for SQL-only tables and SQL-added columns on JPA tables, foreign-key actions across SQL-only/JPA boundaries, and TiDB-specific semantics for generated keys, `LAST_INSERT_ID()`, CHECK enforcement, and the unavailable MySQL triggers. No executable installer should be committed until that manifest is complete and the chosen TiDB tier can be exercised.

### 3I. SQL-owned table DDL and migration-final-state review (first tranche)

The current `main` versions of migrations V32, V33, V40, V48–V55, V56, V57 and V58, plus manual scripts 018, 026, 030, 032, 034, 035, 038, 041, 043 and 045, were fetched and reviewed at the DDL level. This is a source review only; no SQL was executed.

#### SQL-owned tables: final object inventory

| Table | Final source / required state | Fresh-install disposition |
|---|---|---|
| `customer_wallet_accounts` | V32; customer key PK, nonnegative balance CHECK, updated timestamp | Create empty |
| `customer_wallet_transactions` | V32; unique reference key, customer/created index, optional sale FK | Create empty |
| `whatsapp_customer_consents` | V33; customer key PK, phone index, opt-in/source/consent timestamps | Create empty |
| `whatsapp_bill_outbox` | V33 + V35; unique sale and provider message, dispatch index, sale FK; V35 adds exact invoice image BLOB and content-type columns | Create empty; include V35 final columns |
| `appointment_whatsapp_outbox` | V40; unique event key, due/message indexes, appointment FK | Create empty |
| `admin_notifications` | V48; admin/unread/type/time and admin/time indexes | Create empty |
| `admin_push_subscriptions` | V48; unique endpoint hash and admin index | Create empty |
| `pos_eye_test_appointments` | V49 + V50; visitor fields, location FK, phone/date and location/date indexes, type/status CHECKs | Create empty; no visitor seed |
| `pos_prescription_orders` | V51 + V53 + V54 final; order-number/sale/idempotency unique keys, location/status and phone indexes, location/sale FKs, final delivered-order amount CHECK | Create empty; do not replay V53 legacy-row backfill or V54 historical recalculation |
| `pos_prescription_order_payments` | V51 + V52 + V53 final; tendered/change fields, unique idempotency key, order/time index, payment type includes ADVANCE/DELIVERY/REFUND | Create empty |
| `pos_prescription_order_status_history` | V51; order/time index and order FK | Create empty |
| `pos_delivery_orders` | V55; unique order number and sale, location/status and phone indexes, sale/location FKs, status/amount checks | Create empty |
| `pos_sale_payment_idempotency` | V55; unique idempotency key, sale and payment FKs | Create empty |
| `pos_delivery_order_status_history` | V56; order/time index, delivery-order FK and status CHECK | Create empty; omit V56 legacy backfill |
| `pos_wastage_entries` | V57; unique idempotency key, location/date, reason and variant indexes, location/product/variant FKs, reason/quantity/cost checks | Create empty |
| `pos_operating_expenses` | V58; unique expense number and idempotency key, location/date and category indexes, location FK, amount/category/payment checks | Create empty |
| `api_rate_limit_buckets` | Manual 018; SHA-256 bucket PK, expiry index and positive-count CHECK | Create empty; required when rate limiting remains enabled |
| `pos_invoice_sequences` | Manual 045; financial-year PK, nonnegative sequence CHECK | Create table with no row; service lazily creates financial-year counter |
| `direct_goods_receipts` | Manual 026 + 032 + 034 + 043; direct GRN header, fingerprint, invoice adjustment amounts and nonnegative checks | Create empty |
| `direct_goods_receipt_items` | Manual 026 + 028/032 + 038; final expected/received/accepted/damaged/missing quantity model and cost check | Create empty using corrected final quantity model |
| `direct_supplier_returns` | Manual 030 + 032 + 034; unique return/idempotency, fingerprint, supplier/location/GRN FKs | Create empty |
| `direct_supplier_return_items` | Manual 030 + 032; unique return/variant, quantity/cost checks and return/variant FKs | Create empty |
| `supplier_bill_items` | Manual 041; unique direct receipt item, bill/receipt-item/variant FKs, positive quantity/cost/amount, bill and variant indexes | Create empty |

This table inventory deliberately excludes the already-exported JPA tables and is not yet a complete canonical manifest: SQL-added columns and indexes on JPA tables still require object-by-object reconciliation.

#### Important final-state resolutions

1. **Direct GRN quantity model has competing historical definitions.** Manual 026 initially defines a simpler quantity model. Manual 032 creates the corrected `expected_quantity` model, while manual 028 and repair 038 are historical correction paths. A fresh baseline must use the final corrected shape: `expected_quantity`, `received_quantity`, `accepted_quantity`, `damaged_quantity`, `missing_quantity`; `received_quantity = accepted_quantity + damaged_quantity`; `missing_quantity = expected_quantity - received_quantity`. Do not replay 026 then 028/038 on a fresh database.
2. **Direct GRN header final columns** include `request_fingerprint CHAR(64)` and `cgst`, `sgst`, `igst`, `discount`, `charges` as non-null DECIMAL(14,2) defaults of zero. These come from 034 and 043. Keep the nonnegative checks, subject to MySQL enforcement verification.
3. **Direct supplier return final columns** include nullable `request_fingerprint CHAR(64)`; fresh rows are inserted by the application with a fingerprint. Historical upgrade rows were deliberately left NULL by manual 034 because their original request bodies were unavailable.
4. **Supplier bill landed-cost allocation** (JPA-exported table) is altered by manual 035: legacy `goods_receipt_item_id` becomes nullable; add `direct_goods_receipt_item_id`, unique key `(supplier_bill_id, direct_goods_receipt_item_id)`, FK to `direct_goods_receipt_items`, and a CHECK requiring exactly one receipt source. This is a JPA-table delta, not a new table.
5. **Supplier bill credit notes** (JPA-exported table) gain `direct_supplier_return_id`, an index, and an FK to `direct_supplier_returns` through manual 031 / repair 032. The repair script uses dynamic SQL to avoid duplicate additions on upgraded databases; fresh DDL should declare the final column/index/FK once.
6. **Supplier bills** (JPA-exported table) gain the direct-GRN source column through the direct procurement scripts; manual 041 adds `idx_supplier_bills_direct_grn_source`. Include the exact final source FK and index only after checking the complete 022/026/027/032/041 sequence.
7. **Prescription-order V53 backfill** assigns synthetic idempotency keys to existing orders. A fresh schema needs the final NOT NULL columns and unique key, but no legacy backfill. V54's delivered-order advance recalculation is likewise upgrade-only; define its final CHECK directly.
8. **V56 is mixed schema + historical data migration.** Its history table DDL is required; the INSERTs copying old delivered prescription orders and synthesizing history rows are not appropriate for the fresh deployment.
9. **Outbox, wallet, notifications, eye-test, prescription, delivery, wastage and expense tables all start empty.** No customer, transaction, consent, notification, eye-test or delivery history is to be seeded.
10. **Managed MySQL review remains mandatory.** The listed DDL contains CHECK constraints, FK relationships, timestamp defaults and auto-increment keys. Exact enforcement/compatibility must be tested against the selected provider and server version.

#### Still unresolved after this tranche

- Exact full final DDL for JPA-exported tables changed by manual scripts 017, 019, 022–024, 027–029, 031, 033, 036–038, 040, 042, 044 and 046, plus earlier manual SQL.
- Full final DDL and FK actions for `supplier_bills`, `supplier_bill_credit_notes`, `supplier_bill_landed_cost_allocations`, and `supplier_payments` after all overlapping upgrade scripts.
- Exact V35 invoice-image column definitions were previously identified as required; they must be represented in the final canonical column matrix, not just inferred from the V33 create statement.
- Runtime SQL verification for every SQL-owned table and every column (including webhook claim/retry columns and report-only fields).
- Managed-MySQL validation of CHECKs, foreign keys, generated IDs, `LAST_INSERT_ID()`, `FOR UPDATE`, and information_schema-dependent repair logic.

No executable installer was authored in this pass. The next pass should finish the JPA-table deltas and direct-procurement/supplier-ledger final state before generating the normalized manifest.

### 3J. Remaining manual SQL deltas: supplier ledger, refunds, Razorpay and costing

The remaining manual SQL files on `main` were fetched and reviewed, including 017, 019–024, 027–029, 031, 033, 036–037, 039, 042, 044, 046 and the standalone Razorpay webhook claim/retry scripts. This pass resolves several important overlaps with the JPA export and identifies additional fresh-schema requirements.

#### Existing JPA tables that receive manual SQL changes

| Existing table | Final manual SQL delta | Fresh-install treatment |
|---|---|---|
| `customer_orders` | `refund_status VARCHAR(30) NOT NULL DEFAULT 'NONE'` (017); checkout/idempotency and reservation columns are already represented in the export | Retain refund status; do not recreate `order_refunds` if already present in export |
| `pos_returns` | Final `return_type` CHECK allows RETURN, VOID and EXCHANGE (033) | Declare final allowed set directly |
| `pos_shifts` | `open_register_id` is a STORED generated column from canonical `status='OPEN'`; unique key reserves one open shift per register; index `(register_id,status)` (036) | Define generated column and indexes directly; don't replay destructive drop/re-add upgrade script |
| `pos_sales` | Final amount CHECK accounts for wallet redemption: grand total = subtotal - discount - wallet redemption (037); wallet columns from V32 already in export | Define final CHECK directly; validate MySQL generated/check semantics |
| `inventory_locations` | `stock_count_locked BOOLEAN NOT NULL DEFAULT FALSE` (024) | Include if current entity/runtime still maps it; verify exact export presence |
| `suppliers` | GSTIN, payment terms, bank details and notes (027); legacy `supplier_code` and `supplier_name` nullable, phone NOT NULL (028) | Reconcile actual export against final entity contract; preserve legacy fields where runtime/older integrations need them |
| `supplier_bills` | location/direct-GRN IDs, tax/discount/charges, attachment URL (027); bill type label (042); direct-GRN lookup index (041) | Define final columns/index/FKs once |
| `supplier_bill_landed_cost_allocations` | Legacy goods receipt item nullable; add direct GRN item ID, unique pair, FK and exactly-one-source CHECK (035) | Define final dual-source model and both FKs/indexes |
| `supplier_bill_credit_notes` | Add `direct_supplier_return_id`, index and FK (031) | Define final optional direct-return relationship once |
| `razorpay_webhook_events` | `claim_token VARCHAR(36)`, `attempt_count INT NOT NULL DEFAULT 0`, `next_attempt_at`, `processing_started_at`, due index (standalone scripts) | Include all fields/index; the JPA export's base table alone is not the final runtime schema |
| `inventory_balances` | `average_unit_cost DECIMAL(14,4)`, `cost_initialized TINYINT(1) NOT NULL DEFAULT 0`, two cost checks (046) | Include; keep cost NULL/uninitialized for fresh empty stock |
| `stock_movements` | `unit_cost DECIMAL(14,4)`, `inventory_value_delta DECIMAL(16,2)`, unit-cost CHECK (046); actor admin FK/index (023) | Include cost and actor fields/index/FK; no cost backfill |
| `pos_sale_items` | `unit_cost_snapshot DECIMAL(14,4)` and nonnegative CHECK (046) | Include nullable snapshot; no historical backfill |
| `pos_return_items` | `unit_cost_snapshot DECIMAL(14,4)` and nonnegative CHECK (046) | Include nullable snapshot |
| `order_items` | `unit_cost_snapshot DECIMAL(14,4)` and nonnegative CHECK (046) | Include nullable snapshot |

#### Existing JPA tables that must not be duplicated

The uploaded Hibernate export already contains `order_refunds`, `razorpay_settlements`, `razorpay_settlement_entries`, `razorpay_disputes`, `supplier_bills`, `supplier_payments`, `supplier_bill_landed_cost_allocations`, and `supplier_bill_credit_notes`. Therefore manual scripts 017, 020, 021 and 022 are historical schema creation sources for databases that lacked those tables; they are not instructions to create duplicate tables on top of the export. Their definitions still need to be compared against the exported JPA definitions and subsequent ALTER scripts.

#### Refund and Razorpay final-state requirements

- `order_refunds`: unique provider refund ID (nullable after 019), unique request idempotency key, unique (provider payment ID, receipt), order/status, payment lookup indexes, order FK with RESTRICT, positive paise amount and status CHECK. Fresh DB has no refund rows.
- `razorpay_settlements` and `razorpay_settlement_entries`: provider settlement and entry unique keys, reconciliation/payment/order/match indexes, settlement-entry FK with RESTRICT. Fresh DB has no settlement rows.
- `razorpay_disputes`: unique provider dispute ID plus status/deadline, payment and match indexes. Fresh DB has no dispute rows.
- `razorpay_webhook_review_actions`: webhook event FK, action audit fields and event/time index (044). Fresh DB has no review actions.
- `razorpay_webhook_events`: include claim/retry metadata above. The retry script's UPDATE of historical RECEIVED rows is upgrade-only; a fresh empty table needs no backfill.
- `order_refunds` is not a provider settlement or dispute table. Keep all three ledgers distinct.

#### Supplier AP final-state requirements

The final supplier ledger must preserve:
- `supplier_bills`: unique (supplier, invoice number), unique idempotency key, supplier and optional purchase-order FKs, amount/status/type checks, supplier/due/status and PO indexes; plus location and optional direct-GRN references, tax/discount/charges, attachment URL, bill type label and direct-GRN index/FK.
- `supplier_payments`: unique idempotency key, bill/supplier/optional shift FKs, bill/time and supplier/time indexes, positive amount and confirmed status checks. Payment method final CHECK includes CASH, BANK, UPI, CHEQUE, OTHER (029). The initial 022 CHECK omitted CHEQUE, so use the final allowed set.
- `supplier_bill_landed_cost_allocations`: one allocation per bill/legacy receipt item and one per bill/direct-GRN item; exactly one source column must be non-NULL. Keep legacy receipt FK and direct-GRN item FK.
- `supplier_bill_credit_notes`: unique supplier/credit-note number and idempotency key, supplier/bill/legacy-return/direct-return references, issue-date lookup and positive amount/confirmed status checks.
- `supplier_bill_items`: one row per direct-GRN item, positive accepted quantity/cost/line amount, bill/receipt-item/variant FKs and bill/variant indexes.

The initial 022 script's table DDL is not necessarily identical to the current JPA export. The export remains the actual MySQL-generated definition for those four tables; the final manifest must record the exact differences rather than choosing one source wholesale.

#### Appointment booking lock and audit-chain incompatibility

- `appointment_booking_lock` is a singleton mutex table. Fresh install needs exactly `(id=1)`; V43/manual 039 duplicate-safe insert is not business history and is a deterministic concurrency prerequisite.
- Manual 016's tamper-evident admin audit design relies on MySQL triggers that block UPDATE/DELETE. TiDB does not support triggers. Creating only the two JPA audit tables does not reproduce that database-enforced immutability. This remains an explicit production security blocker until a TiDB-compatible design is selected and tested; do not claim equivalent tamper resistance.
- Manual 036's generated-column unique constraint and all CHECK constraints require direct TiDB behavior tests, not assumptions from MySQL.

#### Fresh-install data disposition

- No refunds, settlements, disputes, webhook events, review actions, supplier bills/payments/credit notes, landed-cost allocations, direct GRNs/returns, stock movements, or historical weighted-average cost values are seeded.
- `appointment_booking_lock` gets its one required mutex row.
- The customer identity sequence and other previously identified mutex/sequence rows retain their deterministic-only seed rules.
- Inventory cost initialization remains false with NULL average cost until actual opening stock/purchases are entered and costed through the application.

#### Remaining gates

- Exact comparison of each exported supplier/Razorpay table's columns, types, defaults, indexes, FKs and CHECKs against the source definitions and all ALTERs.
- Verify whether `inventory_locations.stock_count_locked` is already in the export; include it exactly once.
- Inspect `razorpay_webhook_events` complete entity and service contract for all status, payload, signature, provider-event uniqueness and error columns, beyond the claim/retry delta.
- Resolve the TiDB replacement for trigger-enforced audit immutability.
- Test generated-column uniqueness, CHECK enforcement, FK actions, auto-increment IDs and locking/concurrency against the selected TiDB tier.

This is still a source-derived audit, not an executed schema test. No fresh installer has been authored and no SQL has been run.

### 3K. Foundational manual schema: inventory, POS, procurement, audit and stock counts

The remaining foundational manual scripts 001–016 were fetched and reviewed. They contain both original table definitions and later upgrade-only deltas. This section records the fresh-install interpretation and the important conflicts; it does not instruct operators to replay these scripts.

#### Fresh-install object groups

| Object group | Source scripts | Fresh-install treatment |
|---|---|---|
| Product/online-order deltas | 001, 004 | Include product version and final order reservation/payment metadata only once; order item variant snapshots and TEXT prescription JSON must match the JPA export |
| Variant inventory | 002 | JPA-exported tables; preserve product variant SKU/barcode uniqueness, location code uniqueness, balance location+variant uniqueness and stock movement idempotency |
| POS sales/payments | 005 | JPA-exported tables; use the later final sale amount CHECK, wallet fields and cost snapshots |
| Staff authorization | 006 | JPA-exported admins table has role/enabled fields and role CHECK/index; bootstrap only the owner admin, no staff seed |
| Registers/shifts/cash | 007 | JPA-exported tables; final shift schema must use canonical status-based generated `open_register_id` from 036 |
| Returns/refunds | 008, 012, 033 | JPA-exported tables; final return type CHECK includes RETURN, VOID, EXCHANGE |
| Stock count | 009, 013, 024 | JPA-exported tables; include lock flag and cancellation actor/time fields |
| Procurement | 010, 027–029 | JPA-exported ordinary PO/GRN/return tables plus supplier master extensions; separate direct-GRN schema is SQL-owned |
| Reorder audit | 011 | Inventory balance audit actor/time fields and location/reorder index |
| POS exchanges | 014, 033 | JPA-exported exchange and credit settlement tables; retain one-to-one unique keys and exact value reconciliation CHECK |
| Report indexes | 015 | Preserve location/status/date, return status/date/sale and supplier-return PO/date composite indexes |
| Admin audit chain | 016 | Audit event/state tables exist in export; MySQL triggers cannot be ported to TiDB; do not claim append-only database enforcement |
| Provider refund | 017, 019 | `order_refunds` exists in export; final idempotency columns/indexes and nullable provider refund ID are needed |
| Supplier AP | 022, 027–029, 031, 035, 041–043 | Existing JPA tables with later direct-procurement relationships and bill metadata; create final form once |
| Webhook claim/retry | standalone manual scripts | Add claim/retry fields and due index to exported `razorpay_webhook_events`; no legacy retry backfill |
| Costing | 046 | Add nullable cost snapshots and uninitialized weighted-average state; do not fabricate historical cost |

#### Foundational final-state deltas to capture

- `products.version BIGINT NOT NULL DEFAULT 0` (001).
- `customer_orders.payment_creation_status VARCHAR(30) NOT NULL DEFAULT 'NOT_STARTED'`, `reservation_type`, `inventory_location_id` (001); existing export already includes the later checkout/reservation fields, so do not add twice.
- `order_items.variant_id`, `variant_sku`, `variant_name`, `variant_attributes_json VARCHAR(4000)`, and `prescription_json TEXT` (001/004); reconcile exact FK and index against the JPA export.
- `admins.role VARCHAR(20) NOT NULL DEFAULT 'ADMIN'`, `enabled BOOLEAN NOT NULL DEFAULT TRUE`, role CHECK and `(role,enabled)` index (006).
- `pos_shifts.open_register_id` is generated from `status` (not legacy `shift_status`) and uniquely reserves an open register; keep `idx_pos_shifts_register_status(register_id,status)` (036).
- `pos_returns.return_type` CHECK final set is RETURN/VOID/EXCHANGE (012/033).
- `stock_count_sessions.cancelled_by_username`, `cancelled_at` (013).
- `inventory_balances.reorder_level_updated_by`, `reorder_level_updated_at`, plus `idx_inventory_balance_location_reorder(location_id,reorder_level)` (011).
- `inventory_locations.stock_count_locked BOOLEAN NOT NULL DEFAULT FALSE` (009/024). Scripts 009 and 024 both attempt this addition; fresh DDL includes it once.
- `supplier_payments.payment_method` final CHECK includes CASH/BANK/UPI/CHEQUE/OTHER (022/029).
- `supplier_returns` report index `(purchase_order_id,created_at)` (015); this is a distinct ordinary procurement return model from SQL-only `direct_supplier_returns`.
- `pos_sales` final CHECK includes wallet redemption: `grand_total = subtotal - discount_amount - wallet_amount_redeemed` and bounds wallet redemption to the post-discount subtotal (034/037 sequence; verify actual migration name/source).
- POS sale, order, return and procurement item `unit_cost_snapshot` fields from 046 are nullable. `inventory_balances.average_unit_cost` is nullable and `cost_initialized` defaults false.

#### Seed and user-approved setup decisions

The legacy 007 script contains an INSERT that automatically creates a MAIN register for every active location. That is not part of this deployment's agreed fresh-data policy. The production installer must create **no location and no register**. The owner logs in, creates the first location through Location Management, then creates the register with code/name `MAIN` through the UI. The online checkout location code is configured only after that location exists.

Likewise, do not insert the sample `AVP-01` / `MAIN_STORE` locations or any products, variants, suppliers, purchase orders, stock balances, opening stock, POS sales, shifts, staff accounts, or other business records. Only the securely bootstrapped owner administrator is seeded. Deterministic infrastructure singleton rows remain limited to the already identified appointment mutex and customer identity sequence.

#### Conflicts and caution flags

1. Scripts 001 and 004 are overlapping schema reconciliation paths. Script 004 explicitly says variant_id already exists; do not combine both scripts as a linear chain.
2. Scripts 009 and 024 both add `stock_count_locked`; the canonical schema must contain it once.
3. Script 007 creates POS registers/shifts/cash movements and adds `pos_sales.shift_id`, but also auto-seeds MAIN registers. Retain schema, omit the register INSERT.
4. Script 036 is an upgrade repair that drops/recreates generated column/indexes. Fresh DDL must declare the final generated expression directly; never execute its ALTER sequence on a fresh table.
5. Script 016 creates MySQL triggers. TiDB's lack of trigger support means its exact database-enforced tamper protection is unavailable. Application hash chaining and restricted database credentials are not identical to trigger enforcement.
6. Script 010 uses a case-insensitive MySQL 8.0 collation `utf8mb4_0900_ai_ci` for supplier name uniqueness. Confirm TiDB supports the exact collation or choose and test a semantically equivalent collation; changing to binary/case-sensitive uniqueness changes business behavior.
7. Several CHECK constraints encode important cross-column invariants: inventory quantities, return dispositions, exchange reconciliation, stock count quantities, PO received/returned bounds, and cash direction. TiDB enforcement must be verified with negative test inserts/updates, not merely successful DDL.
8. The original scripts contain `CREATE TABLE IF NOT EXISTS`, destructive ALTER repair steps, preflight queries and historical UPDATE statements. None should be concatenated into a fresh installer.

#### Audit status after 3K

The source review now covers manual scripts 001–046 and all current Flyway migrations identified in the repository. However, the canonical manifest is not yet complete: the actual JPA export still needs structured, column-by-column comparison against all these final deltas, and every runtime JDBC/native query must be mapped to the resulting columns. TiDB-specific execution tests remain outstanding. No installer has been authored or run.

### 3L. Structured column-presence comparison against the uploaded JPA export

The uploaded UTF-16LE dump was parsed again at the column level. The parser identified 50 tables and 568 columns. The following comparison checked the expected final manual-migration columns against the actual exported table definitions.

#### Expected final columns confirmed present in the export

| Table | Expected migration-added columns found |
|---|---|
| `products` | `version`, `website_visible`, `archived_at`, `archive_reason`, `archived_stock_quantity` |
| `customer_orders` | payment-creation status, reservation type/location, refund status, checkout idempotency/fingerprint, public customer ID |
| `order_items` | variant ID/SKU/name/attributes, prescription JSON, cost snapshot |
| `admins` | role, enabled |
| `pos_returns` | return type |
| `stock_count_sessions` | cancellation actor and timestamp |
| `inventory_balances` | reorder-level audit fields, average unit cost, cost initialization |
| `inventory_locations` | stock-count lock |
| `suppliers` | GSTIN, payment terms, bank details, notes |
| `supplier_bills` | direct-GRN reference, bill type label, location, tax/discount/charges, attachment |
| `supplier_bill_landed_cost_allocations` | legacy and direct-GRN receipt-item references |
| `supplier_bill_credit_notes` | direct supplier return reference |
| `razorpay_webhook_events` | claim token, attempt count, next-attempt and processing-start timestamps |
| `stock_movements` | admin actor, unit cost and inventory value delta |
| `pos_sale_items`, `pos_return_items` | unit-cost snapshots |
| `pos_sales` | wallet redemption amount |
| `order_refunds` | request idempotency key and provider refund ID |

This is a column-name presence check only. It does not prove that types, nullability, defaults, generated expressions, index definitions, FK actions or CHECK expressions match the final intended schema.

#### Confirmed export mismatch: POS shift generated column

The expected final `pos_shifts.open_register_id` column is **absent** from the uploaded export. Manual script 036 adds it as a STORED generated column based on the open status and creates a unique key to enforce one open shift per register. The export therefore does not represent the complete final state described by the manual migration set.

Fresh-install consequence:
- Include `open_register_id` as a STORED generated expression derived from `CASE WHEN status = 'OPEN' THEN register_id ELSE NULL END` (confirm exact source expression before authoring DDL).
- Include its unique key and the `(register_id,status)` lookup index.
- Do not execute the upgrade script's DROP/ADD sequence on a fresh schema.
- TiDB generated-column support, expression compatibility and unique-NULL behavior must be tested on the chosen tier. If unsupported or semantically different, implement an explicit transactional locking strategy and test concurrent shift opening before production.

This is a concrete reason not to treat the Hibernate export as the final schema by itself.

#### Other column-level observations

- The export already includes `inventory_locations.stock_count_locked`; scripts 009 and 024 must not add it a second time.
- The export includes the direct-GRN and supplier ledger columns previously identified, including the dual-source landed-cost fields and direct-return credit-note reference.
- The export includes webhook claim/retry fields, but the standalone upgrade scripts' historical status updates must not be run against a fresh empty table.
- The export contains the weighted-average cost columns and nullable cost snapshots. Their initial data state must remain empty/uninitialized; do not backfill fabricated historical costs.
- The export contains the customer order refund status and order refund idempotency fields; do not replay the table-creation portions of manual 017/019.

#### Status of the manifest

The current pass provides a reproducible presence/absence check for the listed high-risk migration columns. The full manifest is still not ready: the next pass must compare the full DDL definitions and every index/FK/CHECK against the source, then bind every runtime SQL statement to a verified table/column. The POS shift generated column is a known mismatch that must be explicitly resolved. No production installer was authored or executed.


## 3K. Detailed DDL-to-entity comparison tranche: shifts, locations, suppliers, bills, sales, and returns

The uploaded schema-only export was decoded as UTF-16LE and parsed into 50 `CREATE TABLE` definitions (568 columns). The following comparison was checked against the current `main` entity source and the actual exported DDL. This is a targeted tranche, not yet a complete 50-table reconciliation.

### Confirmed findings

- **`pos_shifts`:** The export contains the JPA-mapped fields, primary key, unique idempotency key, register/status index, cashier/opened index, and register FK. It does not contain the migration-owned generated `open_register_id` column or its unique key. The JPA entity itself only declares the ordinary register/status and cashier/opened indexes. The fresh baseline must explicitly add the generated column and uniqueness rule from the reviewed manual migration; do not assume Hibernate export includes it.
- **`inventory_locations`:** The export contains `stock_count_locked tinyint(1) NOT NULL DEFAULT 0`, matching the entity's explicit column definition. The `code` unique key is present. The `active` field is exported as `bit(1) NOT NULL`; application/JDBC compatibility should be checked on TiDB rather than silently changing the type.
- **`suppliers`:** The export contains all current entity fields and the unique key on `name`. The entity declares `name` as a unique key but does not specify a collation. The fresh baseline must deliberately choose and test the intended case-sensitivity/duplicate-name behavior on TiDB; do not assume TiDB's default collation matches the local MySQL instance.
- **`supplier_bills`:** The export contains the JPA columns, two unique constraints, two secondary indexes, and FKs to `suppliers` and `purchase_orders`. `location_id` and `direct_goods_receipt_id` are scalar `@Column` fields in the entity and are not represented as JPA relationships; the export therefore has no FK for either. Reconcile the intended manual-SQL FK rules explicitly before baseline authoring. Monetary tax/adjustment columns are nullable in the export despite Java field initializers of zero; a Java initializer is not a SQL DEFAULT clause.
- **`pos_sales`:** The export contains the entity's unique invoice/idempotency keys, four declared secondary indexes, customer FK, and all currently mapped columns including wallet totals and balance due. The separate migration CHECK for grand-total/wallet-redemption arithmetic is not represented by the JPA export and must be carried into the final DDL if TiDB enforces it as intended.
- **`pos_returns`:** The export contains both unique keys, both declared secondary indexes, and FKs to sales and shifts. The migration-owned CHECK permitting the final return-type set (`RETURN`, `VOID`, `EXCHANGE`) is not emitted by the JPA export and must be reconciled separately.

### DDL implications

1. Treat Hibernate export as the source for mapped columns and ordinary JPA indexes/FKs only—not as the complete production schema.
2. Keep a separate migration-owned manifest for generated columns, CHECK constraints, SQL-only tables, and FKs absent from entity relationships.
3. For every nullable numeric field with a Java initializer, decide explicitly whether the database should remain nullable/no-default or have a SQL default; do not infer a DB default from Java code.
4. Validate supplier-name collation and boolean/bit handling on the selected TiDB tier before considering the schema production-ready.

### Remaining scope

This comparison does not yet certify all 50 tables, all 568 columns, all 65 secondary indexes, all 50 unique keys, all 53 named constraints, or all runtime SQL statements. No executable fresh-install DDL was generated from this tranche.


## 3L. Detailed DDL-to-entity comparison tranche: identity, catalog, procurement, inventory and payments

This tranche was checked against the uploaded UTF-16LE Hibernate schema export and current entity mappings on `main`. It covers 13 additional exported tables. It is a targeted structural comparison; it does not certify all runtime SQL behavior or TiDB compatibility.

### Findings

- **`admins`:** Export has six columns, username unique key, and defaults for role/enabled. The entity uses a JPA-generated ID. Confirm the production bootstrap's case-insensitive username lookup semantics against the database's actual username collation; do not rely on collation defaults.
- **`admin_action_authorizations`:** All seven mapped columns and unique token-hash key are present. No expiry/consumption lookup index is declared in the current entity/export; assess query plans and add a deliberate index only if the authorization lookup workload needs it.
- **`appointments`:** Export has the nine mapped columns. `whatsapp_opt_in` is emitted as `bit(1)`; verify JDBC boolean reads/writes against TiDB. This entity-backed online appointment table is distinct from the JDBC-owned `pos_eye_test_appointments` workflow.
- **`customers`:** All 14 columns, normalized-mobile unique key and name index are present. Both `name` and `customer_name` are stored; retain both until all consumers and data synchronization behavior are audited. `mobile_normalized` is nullable in the export, so multiple NULL values are permitted by MySQL-style unique-key semantics.
- **`goods_receipts`:** All eight columns, receipt-number/idempotency unique keys, PO/created index and purchase-order FK are present.
- **`inventory_balances`:** All 12 columns, location/variant unique key, variant index, both FKs and nonnegative/reserved-quantity CHECK are present. The CHECK is a TiDB enforcement gate, not yet verified. `cost_initialized` is exported as `bit(1)`; test driver behavior.
- **`products`:** All 17 columns are present, including archive and website visibility fields. The export has no secondary index declared by this entity. Boolean columns are `bit(1)`; test TiDB/JDBC behavior. The entity's nullable `gender` mapping is reflected as nullable in the export.
- **`product_variants`:** All 10 columns, unique SKU/barcode keys, product index and product FK are present. Nullable barcode under a unique key intentionally permits multiple unassigned barcodes under MySQL semantics; verify this behavior on TiDB.
- **`purchase_orders`:** All 12 columns, both unique keys, location/status index, supplier lookup index and location/supplier FKs are present.
- **`supplier_payments`:** All 12 columns, idempotency key, two payment-history indexes and bill/supplier FKs are present. The final payment-method CHECK allowing the supported methods (including CHEQUE) is migration-owned and absent from this Hibernate export. Preserve the final allowed-value set in the fresh schema.
- **`razorpay_webhook_events`:** All 12 entity columns, unique event ID, and status/received index are present. The migration-owned due/retry index is not in the export and must be included from the final migration definition.
- **`pos_payments`:** All seven columns, sale index and sale FK are present. Tendered/change columns are nullable/required exactly as mapped; do not infer a DB default from Java-side values.
- **`pos_registers`:** All six columns, unique location/register-code key and location FK are present. Do not seed a register in the production baseline; create it through Location Management after owner login.

### Cross-cutting schema rules

1. Preserve `bit(1)` versus `tinyint(1)` distinctions from the export until explicit TiDB/JDBC compatibility tests justify a change.
2. Preserve nullable unique-key semantics intentionally for normalized mobile and optional barcode fields.
3. Carry migration-owned CHECK constraints and retry indexes separately; Hibernate export does not contain the full business schema.
4. Keep online appointments and offline eye-test records as separate data models.
5. Do not seed admin/location/register business rows in schema DDL. The owner admin is created by the secure environment-driven bootstrap; location and register are created manually in the UI.

### Remaining scope

The comparison is not yet a complete audit of the remaining exported tables, SQL-only tables, all runtime SQL statements, foreign-key actions, index selectivity, or TiDB DDL compatibility. No executable fresh-install DDL was generated.


## 3M. Detailed DDL-to-entity comparison tranche: returns, exchanges, refunds, Razorpay reconciliation and supplier ledger

Compared the current entity annotations for 14 entities against the previously parsed Hibernate export and migration/manual-SQL inventory. This records mapped structures and migration-owned additions that the JPA export cannot establish by itself.

### POS returns and exchanges

- **`pos_return_items`:** Entity declares return and sale-item FKs, indexes on both, refund/unit-cost snapshots, restock disposition and reason. Preserve nullable `unit_cost_snapshot`; it is a historical cost snapshot and should not be populated with fabricated values for fresh records.
- **`pos_exchanges`:** Three unique keys (return, replacement sale, idempotency) and indexes for original/replacement sale timelines. Four FKs connect original sale, return, replacement sale and shift. Keep all monetary snapshots and request fingerprint.
- **`pos_exchange_credit_settlements`:** One-to-one uniqueness for exchange and replacement sale, plus replacement-sale lookup index. This is separate from ordinary refund payments and must remain in the schema.
- **`pos_refund_payments`:** Return FK and return lookup index; payment method, amount and optional transaction reference. Do not conflate these POS tender refunds with Razorpay online order refunds.
- **`order_refunds`:** Three uniqueness rules (provider refund ID, request idempotency key, payment+receipt), order/status and payment lookup indexes, and order FK. Preserve nullable provider refund ID and receipt during the pending-provider lifecycle.

### Razorpay settlement and dispute records

- **`razorpay_settlements`:** Provider settlement ID unique key, status/date and reconciliation/sync indexes. Stores provider amounts in paise, counts, totals-balanced flag and raw payload. No business seed rows belong in a fresh database.
- **`razorpay_settlement_entries`:** Unique provider entity identity, settlement/payment/order/match indexes and settlement FK. Local order/refund/dispute IDs are optional correlation fields; retain them as nullable because provider records may be unmatched.
- **`razorpay_disputes`:** Unique provider dispute ID and status/deadline, payment and match/event indexes. Local order link is nullable because provider disputes can arrive before a local match. Preserve provider event timestamps and match diagnostics.
- **`razorpay_webhook_events`:** Entity mapping includes event identity, raw payload, status, retry count, next attempt, processing claim timestamp and claim token. Add migration-owned due/retry index separately. No historical retry-claim UPDATE should run during fresh installation.

### Supplier ledger and returns

- **`supplier_bills`:** Supplier/invoice and idempotency unique keys; supplier/due/status and PO indexes. Entity relationships create supplier and optional PO FKs. `location_id` and `direct_goods_receipt_id` are scalar fields, so their intended FKs must be sourced from manual SQL and explicitly reconciled. Tax/discount/charges have Java zero initializers but no explicit SQL defaults in the entity mapping; preserve the exported nullable/no-default behavior unless the application contract is deliberately changed.
- **`supplier_bill_landed_cost_allocations`:** Bill FK and unique legacy receipt-item key. Legacy `goods_receipt_item_id` and direct-GRN `direct_goods_receipt_item_id` are alternate nullable sources. Manual SQL's exactly-one-source CHECK is migration-owned; preserve it only after TiDB CHECK enforcement is proven.
- **`supplier_bill_credit_notes`:** Supplier+credit-note number and idempotency unique keys; bill/date index. JPA relations exist for bill, supplier and legacy supplier return; `direct_supplier_return_id` is a scalar field whose FK must be taken from the manual SQL definition.
- **`suppliers`:** Name unique key plus GST, payment terms, bank details and notes. Manual SQL permits nullable legacy code/name fields where the JPA model requires phone; reconcile actual exported nullability and all service assumptions before DDL generation.
- **`supplier_returns` / `supplier_return_items`:** Ordinary purchase-order supplier returns use their own return-number/idempotency keys, PO/created index, return-item unique pair and FKs. They are not the JDBC direct-supplier-return workflow; retain both table families.

### Fresh-install and TiDB gates

1. Do not seed refunds, settlement entries, disputes, returns, exchanges, supplier bills, payments, credit notes or any other historical business ledger.
2. Keep POS cash refunds, POS exchange credit, online Razorpay refunds and supplier credit notes as distinct accounting flows.
3. Preserve nullable correlation IDs and pending provider lifecycle values; premature NOT NULL or fake placeholder IDs would break reconciliation.
4. Add migration-owned indexes, FKs and CHECK constraints from reviewed final definitions rather than assuming entity export contains them.
5. TiDB compatibility for CHECK constraints, FK behavior, generated columns, unique nullable columns, and locking/transaction patterns remains unverified.

### Remaining scope

This tranche does not certify every exported column/type/default, FK delete/update action, SQL query projection, or TiDB execution behavior. The remaining entity/table families and runtime SQL statements still require review. No executable baseline was generated.


## 3N. Consolidated remaining JPA schema-family audit: orders, POS, inventory, stock counts, identity, messaging and admin audit

This consolidated pass reviewed the remaining entity families against the uploaded 50-table Hibernate export, current entity annotations on `main`, and the already inventoried manual/Flyway SQL. It intentionally groups related domains into one audit task. It is not a claim that every SQL projection, index execution plan, or TiDB behavior has been tested.

### Customer orders and order items

- **`customer_orders` (`Order` entity):** Retain public customer ID, WhatsApp opt-in, customer link, checkout idempotency key/fingerprint, refund/payment-creation states, reservation expiry/type/stock flag, inventory location, shipment timestamp and tracking fields. Migration-added columns are already in the export; do not replay their ALTERs. Preserve unique checkout idempotency and provider/order reference constraints from final SQL. The inventory location is a scalar mapping in the entity, so any FK must be sourced from reviewed SQL, not assumed from JPA.
- **`order_items`:** Retain nullable cost snapshot, prescription JSON, variant ID/SKU/name/attributes snapshots. These snapshots preserve the item as sold even if catalog data changes. Do not require variant IDs for legacy/non-variant product lines unless the service contract guarantees them.
- **`order_refunds`:** Already covered in 3M; keep provider refund lifecycle, request idempotency, payment receipt uniqueness and nullable provider identifiers.

### POS sales, items, tenders, shifts and cash movements

- **`pos_sales`:** Preserve invoice and idempotency unique keys, customer/location/shift references, totals, balance due, wallet earned/redeemed, status, discount reason and request fingerprint. Keep the migration-owned grand-total/wallet CHECK in the canonical schema if TiDB enforces it correctly.
- **`pos_sale_items`:** Preserve sale/product/variant links, SKU/name/variant snapshots, quantity, price and line total, nullable unit-cost snapshot, sale type, lens details and prescription fields. Entity mapping explicitly declares sale/product/variant indexes. Keep the existing prescription/lens columns from the export; do not add them a second time.
- **`pos_payments`:** Sale FK and sale lookup index; tendered amount remains nullable; change amount is mapped non-null. Preserve transaction reference as optional.
- **`pos_shifts`:** Preserve register/status and cashier/opened indexes, idempotency key and register FK. The migration-owned generated `open_register_id` plus unique key is not in Hibernate export and remains a required final-schema delta. Its TiDB generated-column/unique-NULL behavior is an explicit test gate.
- **`pos_cash_movements`:** Shift FK, idempotency unique key, shift/created index, movement type, currency, amount and optional reference fields. This is a distinct cash ledger; do not derive cash movement rows from tender totals at install time.
- **`pos_returns`, `pos_return_items`, `pos_refund_payments`, `pos_exchanges`, `pos_exchange_credit_settlements`:** See 3M for keys, FKs, snapshots and distinct accounting behavior. Preserve the final return-type CHECK and do not seed ledger records.

### Inventory, procurement receipt and stock count

- **`inventory_locations`:** Unique location code and stock-count lock flag. No production location row is seeded.
- **`inventory_balances`:** Unique location/variant pair, nonnegative/reserved CHECK, reorder level and cost initialization fields. Cost snapshot values remain uninitialized in a fresh database; no opening-stock or average-cost backfill.
- **`stock_movements`:** Location/variant FKs, idempotency uniqueness, query indexes, movement and reservation deltas, after-state snapshots, optional cost/value deltas, reference and actor fields. Preserve the CHECK on quantity/reservation invariants. Runtime stock ledger requires atomic transaction semantics and concurrency testing.
- **`stock_count_sessions` / `stock_count_lines`:** Location/status and session lookup indexes, unique session/variant pair, session and variant FKs, snapshot quantity and optional counted quantity/actor/time. The location-level `stock_count_locked` flag coordinates active counts. Do not seed stock-count sessions or lines.
- **`purchase_orders` / `purchase_order_items`:** Supplier/location FKs, unique order/idempotency keys, location/status index, unique order/variant line, ordered/received/returned quantities and cost/line totals. No supplier or purchase-order records are seeded.
- **`goods_receipts` / `goods_receipt_items`:** PO FK, receipt/idempotency keys, PO-created index, unique receipt/PO-item pair. Keep these ordinary PO receipts separate from JDBC direct-GRN tables.
- **`supplier_returns` / `supplier_return_items`:** Ordinary PO-linked returns; direct supplier return tables remain separate and SQL-owned.

### Customer identity and online messaging

- **`customer_identity_registry`:** Customer key primary key and public customer ID unique key; CHAR widths are intentional. No historical customer/order/POS backfill belongs in fresh installation.
- **`customer_identity_sequence`:** Singleton sequence table; seed only `(id=1,next_value=1)` so the first newly created customer receives the first fresh public sequence value. Confirm service locking/atomic increment behavior on TiDB.
- **`online_order_whatsapp_outbox`:** Unique event key and due-work index; order/event/recipient/template/parameters/status/retry/provider message/timestamps. Empty at installation. This is not the same table as the separate SQL-owned `whatsapp_bill_outbox` or `appointment_whatsapp_outbox`.
- **`appointments`:** Online appointment entity with WhatsApp opt-in; keep distinct from the JDBC offline eye-test history table.
- **`marketing_banners`, `offer_bars`, `website_images`:** JPA-managed website content tables. Production bootstrap has website-image seeding disabled; start empty unless the owner later adds content through the application.

### Admin audit chain: production security blocker

- **`admin_audit_events`:** Entity stores actor/request metadata, previous hash and event hash, with created/actor/path indexes. The entity's append-oriented fields do not prevent direct SQL UPDATE/DELETE.
- **`admin_audit_chain_state`:** Stores last event ID/hash used by the chain writer.
- Manual SQL 016 relies on MySQL triggers to reject UPDATE/DELETE. TiDB does not support those triggers. Do not silently omit the triggers and describe the audit chain as tamper-proof. Before production, choose and implement a TiDB-compatible control (for example, application/database-role separation plus externally anchored signed checkpoints or an independent append-only audit sink), document the threat model, and test unauthorized mutation attempts. This is a release blocker if tamper-evident audit guarantees are required.
- **`admin_action_authorizations` and `razorpay_webhook_review_actions`:** Preserve unique authorization token hash and webhook review event/action history. Review index coverage for expiry/consumption and event/created queries against actual SQL access patterns.

### Consolidated fresh-install seed policy

Only deterministic technical singleton rows are candidates for insertion:
- `customer_identity_sequence`: `(1,1)`.
- `appointment_booking_lock`: `(1,0)` (documented in earlier sections).

Keep all of these empty: admins (created through secure environment bootstrap), locations, registers, products, variants, customers, suppliers, purchase orders, stock balances, stock movements, counts, POS sales/payments/returns, customer orders, refunds, settlements, disputes, appointments, eye tests, prescription orders, delivery orders, wallet balances/transactions, WhatsApp outboxes, notifications and website content. The first store location and register are created manually through the UI; do not insert a default `MAIN` register in SQL.

### Consolidated unresolved gates before baseline authoring

1. Finish parser-backed exact comparison of all 50 exported tables: each column's SQL type, length/precision, nullability, default, generated expression, PK, unique key, secondary index, FK action and CHECK expression. Prior counts (568 columns, 49 PKs, 50 unique keys, 65 secondary indexes, 53 named constraints, three CHECKs) are census figures, not a complete verification matrix.
2. Trace every JDBC/native SQL statement and repository query to exact column usage, including SQL-only tables and all report projections.
3. Resolve all scalar-FK deltas and SQL-only tables into one canonical relationship manifest.
4. Test TiDB behavior for CHECK enforcement, generated columns, nullable unique keys, collations, BIT/TINYINT booleans, FK actions, `FOR UPDATE`, `LAST_INSERT_ID()`, upsert syntax, window functions and transaction isolation/concurrency.
5. Resolve audit-chain trigger incompatibility and confirm the selected TiDB tier's TLS/connection settings.
6. Only then generate a fresh-install baseline and run it against an empty disposable TiDB database, followed by Hibernate `ddl-auto=validate`, integration tests and concurrency tests.

No production data migration or historical backfill is authorized. No executable installer is included in this audit section.


## 3O. Runtime JDBC/native SQL dependency audit: transactional workflows and operational tables

This pass inspected current `main` implementations of order/checkout, inventory, procurement, stock count, POS return/exchange, direct goods receipt/return, delivery, prescription orders, reporting, rate limiting, customer identity, notifications and WhatsApp outboxes. The following is a runtime dependency map, not a substitute for executing every query against TiDB.

### Runtime table-to-workflow map

| Runtime owner | Tables read/written or joined | Operational requirements |
|---|---|---|
| `ApiRateLimitService` | `api_rate_limit_buckets` | Atomic upsert increments; expiry cleanup uses bounded DELETE; required while rate limiting is enabled. |
| `CustomerIdentityService` | `customer_identity_sequence`, `customer_identity_registry` | Singleton sequence row; `SELECT ... FOR UPDATE`, increment, registry insert; seed sequence only at (1,1). |
| `PosInvoiceNumberService` | `pos_invoice_sequences` | Creates financial-year row on first use, then atomic increment/read; no seed row. |
| `PosCheckoutService` | JPA POS tables plus `customer_wallet_accounts`, `customer_wallet_transactions` | Wallet account upsert, row lock, balance update and immutable transaction ledger in the sale transaction. |
| `InventoryService` | JPA inventory/POS/online/procurement tables plus direct GRN and landed-cost tables | Stock mutations and source-cost recovery depend on receipts, supplier bills, allocations and direct receipt lines. Preserve source links and nullable cost snapshots. |
| `PosDeliveryOrderService` | `pos_delivery_orders`, `pos_delivery_order_status_history`, `pos_sale_payment_idempotency`, POS sale/item/payment/product tables | Uses `information_schema.tables`, `LAST_INSERT_ID()`, row locks, multi-table UPDATE and idempotent payment records. |
| `PosPrescriptionOrderService` | `pos_prescription_orders`, `pos_prescription_order_payments`, `pos_prescription_order_status_history`, products/variants and POS sales/payments | Uses row locks, `LAST_INSERT_ID()`, advance/refund/delivery transitions and payment idempotency. Final V52–V54 payment schema is required. |
| `PosReportService` | POS and online sales/items, returns, refunds, inventory, stock movements, wastage, operating expenses, supplier bills/payments/credit notes, purchase orders/suppliers/customers | Many reporting projections require exact alias/column names and location/date indexes. V57 wastage and V58 expenses are live dependencies. |
| `DirectGoodsReceiptService` | direct goods receipt header/items, suppliers, variants/products, direct supplier returns, supplier bills/items/payments, landed-cost allocations | Draft/confirm/cancel lifecycle; row locks on receipt and items; posting updates inventory and supplier ledger. |
| `DirectSupplierReturnService` | direct supplier returns/items, direct GRN header/items, suppliers/products/variants | Computes remaining returnable quantities from accepted receipt lines less confirmed returns; preserves original unit cost. |
| `OnlineOrderWhatsAppService` | `online_order_whatsapp_outbox`, `customer_orders` | Opt-in gate, unique event key, due-work polling, attempt count and retry timestamps. |
| `AppointmentWhatsAppService` | `appointment_whatsapp_outbox`, appointments | Event-key deduplication, send claims, delivery status callbacks and retry state. |
| `AdminNotificationService` | `admins`, `admin_notifications`, `admin_push_subscriptions` | Enabled-admin lookup, notification inserts, endpoint subscription lifecycle and cleanup. |

### Important query/schema contracts confirmed

1. **Wallet ledger:** `customer_wallet_accounts.customer_key` is the upsert/lock key. The balance row and matching `customer_wallet_transactions` entry must commit atomically. A schema with only a balance column but no transaction ledger is incomplete.
2. **Customer identity:** service ensures singleton sequence exists, locks it, increments it and inserts registry mapping. The fresh deterministic seed is `(id=1,next_value=1)`; do not run historical customer/order/POS backfills.
3. **Invoice numbering:** service creates the current financial-year row lazily. Do not pre-create a guessed financial year.
4. **Delivery payment idempotency:** `pos_sale_payment_idempotency` prevents duplicate balance collection. It is not interchangeable with POS sale idempotency or prescription-order payment idempotency.
5. **Prescription payments:** payment types include advance, delivery and refund. Preserve final tendered/change amounts and V53 idempotency columns/unique key, not just the initial V51 table definition.
6. **Direct GRN costing:** source cost recovery joins ordinary receipt items to receipt/PO/PO-item, then reconciles supplier bill allocations; direct receipt cost recovery uses direct receipt header/items and direct allocations. Preserve both nullable source-item columns and exactly-one-source invariant.
7. **Reports:** report queries join both POS and online order line snapshots, subtract returns/refunds, and read wastage/operating-expense tables. A schema omitting V57/V58 will fail reporting even if checkout starts.
8. **Outboxes:** online-order, online-appointment, POS bill and appointment WhatsApp outboxes have different event identities and payload columns. Do not collapse them into one generic table during baseline generation.

### TiDB compatibility and correctness gates from actual SQL

- `INSERT ... ON DUPLICATE KEY UPDATE` is used by rate-limit buckets, wallet account creation and outbox event deduplication.
- `SELECT ... FOR UPDATE` is used for wallet balances, customer identity sequence, delivery/payment state, prescription order state, direct goods receipts and stock/wastage updates.
- `LAST_INSERT_ID()` is used after inserts in delivery and prescription flows (and reporting wastage writes).
- Bounded `DELETE ... LIMIT`, `DATE_ADD`, `NOW()`, `CURRENT_TIMESTAMP`, `information_schema.tables`, multi-table UPDATE and window functions are used in the runtime.
- These statements must be executed on the chosen TiDB tier/version with concurrent transactions; syntax acceptance alone is not proof of correct lock/isolation semantics.
- Delivery service checks for table existence at runtime. Do not rely on that check as schema installation: production should fail deployment/health checks if required tables are missing rather than quietly disabling a feature.
- SQL report filters and indexes need explain-plan review with representative fresh and populated datasets. Empty fresh data does not validate query performance.

### Still outstanding before claiming complete runtime coverage

This pass does not yet establish exhaustive coverage of every SQL statement in every service, controller, scheduled job, repository native query, or migration. Remaining targeted inspection includes Razorpay webhook/refund/settlement/dispute persistence details, admin audit writes and checkpoint integrity, eye-test JDBC controller SQL, prescription/delivery final DDL column-by-column, appointment lock/outbox behavior, and a machine-generated source-to-schema dependency matrix. No TiDB execution or fresh-database integration test has been run.


## 3P. Consolidated Razorpay, offline eye-test, webhook review and audit-chain persistence audit

This pass inspected the current webhook/refund/settlement/dispute services and repositories, the offline eye-test JDBC controller, and the admin audit-chain service. It also checked the corresponding JPA-export table definitions where present.

### Razorpay webhook event lifecycle

- `razorpay_webhook_events` export contains: auto-increment ID; attempt count; nullable claim token, next-attempt timestamp, processed timestamp, processing error and processing-start timestamp; unique event ID; event type; raw payload; received timestamp; status.
- Exported indexes: unique `event_id`; `(status, received_at)`. Repository also selects due/retry work and locks events for processing. The migration-owned due/retry index noted earlier must be included in the final schema and its exact predicate/order columns checked against repository JPQL.
- Webhook event ingestion is idempotent by provider event ID. Processing locks the event row, updates event state and dispatches payment/refund effects. Keep event persistence and downstream order/refund state transitions transactional where the service declares them.
- Review actions are append records: `razorpay_webhook_review_actions` has event ID, actor, action, reason and creation time, with `(webhook_event_id, created_at)` index. It is intentionally separate from webhook event state.
- Review queue queries are status/received-time ordered and event rows are locked before manual review action. Keep the action table append-only at application level and retain the event/created index.
- Reconciliation and settlement services lock existing settlement/provider-entry rows before merging refreshed provider data. Preserve unique provider settlement ID and unique `(settlement_id, provider_entity_id, entry_type)`; do not seed provider records.
- Settlement entry matching correlates payment/order/refund/dispute IDs independently. Local IDs remain nullable so unmatched provider entries can be retained for manual review rather than discarded.
- Disputes are uniquely keyed by provider dispute ID and may have a nullable local order match. Preserve last provider event identity/type/time and match diagnostics to make repeated or out-of-order events reconcilable.
- Refund reconciliation locks the local order and refund rows, reconciles provider refund IDs and receipt/idempotency keys, and updates the order refund lifecycle. Do not weaken nullable provider refund identity or remove the three independent refund uniqueness guarantees.

### Offline eye-test JDBC contract

- `PosEyeTestAppointmentController` directly inserts into, lists, counts and fetches `pos_eye_test_appointments`; this is not the JPA `appointments` table.
- The controller uses a generated-key holder and reads the inserted record back. The final SQL-owned table must include every inserted field, not merely the fields serialized in the response.
- Required persisted fields confirmed in the controller contract include location, visitor name and phone, normalized phone, optional age/gender/profession/address, appointment type (currently written as WALK_IN), business date/time, status (currently written as BOOKED), examiner, JSON power readings, remarks, created-by and timestamps. The location FK and phone/date plus location/date indexes remain part of the final schema.
- Some persisted operational fields are intentionally hidden from the API response. Do not drop them from DDL based on serializer visibility alone.
- The existing controller currently writes appointment-like type/status metadata even though the desired product wording/flow may evolve. A future application refactor must update controller insert/select/filters and DDL together; this audit does not remove columns or silently change the current backend contract.
- Fresh production schema must create this table empty. Do not create sample visitors, eye-test readings or appointments.

### Admin audit-chain behavior and TiDB security gap

- `AdminAuditEventService` writes audit events in a separate `REQUIRES_NEW` transaction and locks singleton chain state row ID 1 before appending. This serializes normal application writers and maintains previous-hash/event-hash linkage.
- The chain-state table requires a deterministic technical singleton row with ID 1 and initial hash matching the service's genesis constant. The exact seed value must be taken from the current service constant when authoring the installer; do not invent a hash.
- Verification recomputes event linkage and hashes, but application verification does not stop a database principal from modifying or deleting historical rows.
- Manual SQL 016's UPDATE/DELETE-denial triggers cannot be installed on TiDB. Therefore a TiDB deployment cannot claim database-enforced immutability with the current design. Before production, implement and test an explicit replacement: restrict application DB privileges to the minimum needed, separate append writer from read/verification access where possible, externally anchor signed periodic chain checkpoints or export events to an independently controlled append-only sink, and alert on chain verification failure. The exact design must be selected and threat-modelled, not merely described as “append-only.”
- Do not seed any audit events. Seed only chain-state row 1 with the exact application genesis hash after confirming service behavior.

### Remaining schema-manifest gates

1. Verify exact final webhook due/retry index definition against repository query predicates/order.
2. Extract the exact eye-test DDL from migrations V49/V50 and reconcile every insert/select/filter field with the controller, including nullable/default behavior and FK/index names.
3. Extract exact audit genesis hash and determine a TiDB-compatible immutable/externally anchored audit design before production.
4. Run webhook duplicate delivery, concurrent processing, refund reconciliation, settlement refresh and eye-test insert/read tests on the chosen TiDB tier.
5. Verify all JPA locking queries and JDBC `FOR UPDATE` behavior under concurrent transactions; no such TiDB test has yet been run.

This section records source-level dependencies only. It does not certify TiDB compatibility or production readiness and does not create an executable installer.


## 3Q. Exact final-state contracts for the newest SQL-owned feature tables

This section reconciles the actual V49–V58 migration definitions, rather than relying only on the earlier table inventory. These are final fresh-install shapes; historical migration backfills are deliberately excluded.

### Eye-test history

`pos_eye_test_appointments` final columns:
- `id BIGINT AUTO_INCREMENT`, `location_id BIGINT NOT NULL`, `customer_name VARCHAR(150) NOT NULL`, `phone_normalized VARCHAR(10) NOT NULL`.
- `age INT NULL`, `gender VARCHAR(30) NULL`, `profession VARCHAR(100) NULL`, `address VARCHAR(1000) NULL`.
- `appointment_type VARCHAR(20) NOT NULL`, `appointment_date DATE NOT NULL`, `appointment_time TIME NULL`, `status VARCHAR(20) NOT NULL`.
- `examiner VARCHAR(150) NULL`, `power_readings TEXT NULL`, `remarks VARCHAR(2000) NULL`, `created_by VARCHAR(100) NOT NULL`, `created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP`, `updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP`.
- PK `id`; indexes `(phone_normalized, appointment_date, id)` and `(location_id, appointment_date, status)`; FK `location_id -> inventory_locations(id)`.
- MySQL checks constrain type to WALK_IN/SCHEDULED and status to BOOKED/CHECKED_IN/COMPLETED/CANCELLED/NO_SHOW. The deployed controller currently inserts WALK_IN and BOOKED. The product-level decision to simplify this feature must be implemented as a coordinated controller/API/UI/schema change, not by deleting columns from the installer alone.

### Prescription orders

`pos_prescription_orders` final shape is V51 plus V53/V54:
- V51 base fields: order number, location/customer identity and snapshots, status/date, item/prescription JSON snapshots, subtotal/discount/grand/advance/balance amounts, optional sale ID, actor fields, timestamps, delivered/cancelled metadata, optimistic version.
- V53 adds non-null `idempotency_key VARCHAR(150)` and `request_fingerprint CHAR(64)`, unique `idempotency_key`. V53's UPDATE that manufactures LEGACY keys is a historical-row backfill and must not run for fresh data.
- Unique order number and nullable unique sale ID; indexes `(location_id,status,created_at,id)` and `(customer_phone,created_at,id)`; FKs to inventory location and POS sale.
- Final amount invariant differs by status: for non-delivered orders, advance plus balance equals grand total; delivered orders require zero balance and advance no greater than grand total. Preserve the final V54 check semantics.

`pos_prescription_order_payments` final shape:
- Base order/payment type/method/amount/reference/idempotency/shift/actor/timestamp fields; V52 adds nullable `tendered_amount DECIMAL(12,2)` and `change_amount DECIMAL(12,2) NOT NULL DEFAULT 0`.
- Final payment types are ADVANCE, DELIVERY, REFUND; methods CASH, UPI, CARD; amount must be positive. Idempotency key is unique; index `(order_id,created_at,id)`; FK to prescription order.
- `pos_prescription_order_status_history` records transitions, actor and timestamp; index `(order_id,created_at,id)`, FK to order, and final allowed destination statuses PENDING/READY_FOR_DELIVERY/DELIVERED/CANCELLED.
- Fresh install creates all three tables empty; do not run V54 historical advance recalculation.

### Delivery tracking

- `pos_delivery_orders`: unique order number and sale ID; location/status/date and phone/date indexes; FKs to POS sale and location; status values PENDING/FOR_DELIVERY/COMPLETED; amount snapshots and item/prescription snapshots; actor/timestamps/completion/version fields.
- `pos_sale_payment_idempotency`: unique idempotency key, sale and payment foreign keys, amount/method/timestamp. It is not interchangeable with sale checkout or prescription-payment idempotency.
- `pos_delivery_order_status_history`: FK to delivery order, `(delivery_order_id,created_at,id)` index, final statuses PENDING/FOR_DELIVERY/COMPLETED.
- V56's delivered-prescription legacy copy and history synthesis must not run on a fresh database. There are no historical prescription orders to convert.

### Wastage and operating expenses

- `pos_wastage_entries`: immutable event snapshot fields for location/product/variant/name/SKU/reason/quantity/optional cost/idempotency/actor/time. Unique idempotency key; indexes by location/date, reason/date and variant/date; FKs to location, product and variant. Reason enum: DAMAGED, EXPIRED, LOST_MISSING, SUPPLIER_DAMAGED. Quantity positive; cost null or non-negative.
- `pos_operating_expenses`: unique expense number and idempotency key; indexes by location/date and category/date; FK to location. Amount positive; categories FIXED_PAYROLL/FIXED_RENT/UTILITIES/OPERATIONS/MAINTENANCE/OTHER; payment modes CASH/UPI/CARD/BANK_TRANSFER/CHEQUE.
- Both are live reporting dependencies. Create tables empty; do not seed fake expense/wastage rows.

### Wallet, identity and WhatsApp final-state details

- Wallet account keyed by customer key with non-negative balance; wallet transaction unique reference key, customer/date/id index and optional sale FK. POS sales already include wallet earned/redeemed fields in the JPA export, so do not re-add those columns.
- WhatsApp consent keyed by customer key with phone lookup index. POS bill outbox has one row per sale, unique provider message ID, dispatch index and optional invoice image/content type from V35. Outbox is distinct from online-order and appointment outboxes.
- Customer identity registry is keyed by customer key and unique public ID; sequence is a singleton. V37's customer discovery, registry population, historical order/sale updates and sequence count are data backfills, not fresh-install work. Seed sequence as `(id=1,next_value=1)` only.
- Appointment booking mutex is a technical singleton; seed `(id=1)` according to the current runtime contract. Do not seed bookings.
- V48 notification and push-subscription tables start empty.

### TiDB compatibility gates, now explicit

The source SQL includes MySQL-specific patterns that must be separately validated or rewritten for the chosen TiDB tier: `REGEXP_REPLACE`, `ROW_NUMBER()`, `CAST(... AS BINARY)`, `ON DUPLICATE KEY UPDATE`, `VALUES(col)`, `INSERT IGNORE`, CHECK constraints, `DATETIME(6)`, `CURRENT_TIMESTAMP(6)`, `AUTO_INCREMENT`, multi-statement prepared DDL, and FK actions. Do not infer support from MySQL 8 compatibility alone. In particular, CHECK enforcement must be demonstrated on the selected TiDB cluster, not assumed from successful DDL parsing.

### Audit-chain genesis value

The current application genesis hash is exactly 64 zero characters:
`0000000000000000000000000000000000000000000000000000000000000000`.
If the singleton chain-state row is included in fresh install, seed `id=1` with this exact value and a null last-event ID. This seed alone does not provide tamper resistance; the TiDB trigger limitation remains a production security blocker until an independently anchored design is implemented.

### Validation status

The contracts above are source-reconciled. They have not yet been executed against TiDB. The final installer must be tested from an empty database, and each check/FK/index/transaction contract must be verified on the actual selected TiDB tier. No historical customer, order, prescription, delivery, WhatsApp or audit-event data is seeded.


## 3R. Manual SQL-only table contracts and migration-variant conflicts

The manual SQL files were inspected directly for the production-only tables that the JPA export cannot supply. The installer must use final runtime shapes, not replay these scripts in numeric order.

### Confirmed SQL-only objects

- `api_rate_limit_buckets`: SHA-256 bucket primary key, microsecond window/expiry timestamps, request count, expiry index and positive-count check. Required while the default production rate limiter is enabled. Empty at install.
- `pos_invoice_sequences`: financial-year primary key, last number default zero, updated timestamp and non-negative check. Service lazily creates the active financial-year row; do not guess or seed a financial year.
- `razorpay_settlements` and `razorpay_settlement_entries`: unique provider settlement ID; unique settlement/provider-entity/type tuple; provider status/reconciliation indexes; nullable local order/refund/dispute matches; FK from entry to settlement. Empty at install.
- `razorpay_disputes`: unique provider dispute ID; status/deadline, payment and match/event indexes; nullable local order; provider event metadata. Empty at install.
- `order_refunds`: provider refund ID unique, order/status and payment indexes, order FK with RESTRICT, positive amount and status check. JPA export already includes the table, so the fresh baseline must use the reconciled JPA final mapping and add only missing migration-owned fields/constraints; do not create it twice.
- Supplier AP tables: `supplier_bills`, `supplier_payments`, `supplier_bill_landed_cost_allocations`, `supplier_bill_credit_notes`, and `supplier_bill_items`. Preserve supplier/invoice and idempotency uniqueness, payment/bill/shift FKs, landed-cost receipt-item uniqueness, credit-note return linkage, accepted-quantity and positive amount constraints. The first four tables are already present in the JPA export; `supplier_bill_items` is not.
- Direct procurement: `direct_goods_receipts`, `direct_goods_receipt_items`, `direct_supplier_returns`, `direct_supplier_return_items`. These are live JDBC dependencies and must be present; no receipt or return rows are seeded.
- Admin audit: the manual MySQL script creates audit events/state and two UPDATE/DELETE triggers. The tables are JPA-exported, but the triggers cannot be used on TiDB. The exact genesis hash is documented in 3Q; trigger replacement remains unresolved.
- Rate limiting and invoice numbering must not be disabled just to avoid installing their tables.

### Critical direct-GRN schema conflict

There are two materially different definitions of `direct_goods_receipt_items` in the repository history:
- Manual 026's initial definition has received/accepted/damaged/missing quantities but no `expected_quantity`.
- Manual 032's repair definition includes `expected_quantity` and a stricter reconciliation check: received cannot exceed expected; received equals accepted plus damaged; missing equals expected minus received.
- Manual 032 explicitly describes the corrected model from migration 028. It is therefore not safe to copy manual 026 as the final schema or replay 026 then 032 blindly.
- The final fresh installer must adopt the corrected expected/received quantity model and reconcile it against the current DirectGoodsReceiptService SQL and DTO fields. This conflict is a hard stop until that final source comparison is complete.

### Supplier bill direct-GRN linkage

- Manual 041 adds `supplier_bill_items` with one unique bill item per direct GRN item, bill/receipt-item/variant FKs, positive accepted quantity/unit cost/line amount and bill/variant indexes.
- It also adds `supplier_bills.direct_goods_receipt_id` and a supporting index. The JPA export's `supplier_bills` mapping does not by itself prove this column/index exists in the fresh schema; compare exact exported columns before adding it.
- Manual 032 repairs the credit-note link to direct supplier returns using conditional prepared DDL. Do not carry dynamic information_schema prepared DDL into the fresh installer; declare the final nullable FK column, index and FK directly once.

### Fresh install seed policy (confirmed)

Only deterministic technical singleton rows are eligible:
1. `customer_identity_sequence(id=1,next_value=1)`.
2. `appointment_booking_lock(id=1)`.
3. `admin_audit_chain_state(id=1,last_event_id=NULL,last_hash=<64 zero characters>)`, only if the audit-chain writer remains enabled and the TiDB threat-model decision has been explicitly accepted.

No location, register, admin SQL row, customer, supplier, product, stock, sale, online order, appointment, eye-test, prescription, delivery, refund, settlement, dispute, expense, wastage or WhatsApp outbox records are seeded. Owner admin remains environment-bootstrapped by the backend; location/register are created in the UI.

### Installer blockers from this pass

1. Resolve the direct-GRN quantity model against the current service/controller and exact manual 028 file.
2. Reconcile the supplier-bill direct-GRN source column and direct-return credit-note FK with JPA export.
3. Reconcile exact `order_refunds`, settlement, dispute, supplier bill/payment/credit note table mappings and indexes; do not duplicate exported tables.
4. Design TiDB-safe audit integrity controls and verify database privilege support for the chosen cluster.
5. Test CHECK enforcement and all JDBC SQL on the selected TiDB tier before calling the schema production-ready.

This is a source-level reconciliation update only. It is not the executable installer and no TiDB DDL has been run.


### 3S. Direct procurement source-to-DDL reconciliation (current service contract)

The current `DirectGoodsReceiptService` and `DirectSupplierReturnService` were compared against manual 026/028/030/031/032/041.

**The final direct goods receipt header is wider than manual 026/032's original CREATE TABLE.** Current service inserts and reads:
- Base header: receipt number, supplier/location, status, reason, idempotency key, request fingerprint, created/confirmed actor and timestamps.
- Tax/cost fields: `cgst`, `sgst`, `igst`, `discount`, `charges`.
- Service uses these values in receipt details and supplier AP reporting. A fresh installer omitting them will fail the live GRN flow even though the old manual CREATE TABLE succeeds.

**The final direct receipt item uses the corrected V28 quantity model:**
- `expected_quantity`, `received_quantity`, `accepted_quantity`, `damaged_quantity`, `missing_quantity`, `unit_cost`, optional batch/serial.
- Current service inserts, selects and reports every quantity field.
- Final invariant from manual 028/032: expected positive; received between zero and expected; accepted/damaged non-negative; received = accepted + damaged; missing = expected - received. Manual 026's earlier definition is not the final contract.

**The final direct supplier return header also requires idempotency fingerprint:**
- return number, direct GRN ID, supplier/location, reason, idempotency key, request fingerprint, creator, status and timestamp.
- Return items are unique by (return_id, variant_id), with positive quantity, non-negative cost, and FKs to header and variant.
- Return creation locks the source GRN and compares aggregate accepted/returned quantities before inserting. Preserve transaction and row-lock behavior.

**Supplier AP integration requires more than manual 022's initial DDL:**
- Current GRN confirmation inserts supplier bills with `location_id`, `direct_goods_receipt_id`, tax/discount/charges and standard supplier invoice/payment fields.
- It inserts `supplier_bill_items` linking each accepted direct GRN item, with a unique receipt-line key and accepted quantity/unit cost/line amount.
- Supplier bill detail/report queries read `direct_goods_receipt_id`, `location_id`, CGST/SGST/IGST, discount, charges, paid and credited amounts.
- Manual 041 adds the direct-GRN source index and item table; earlier manual scripts 027/028/031/032 extend supplier and credit-note columns. Final installer must consolidate all final columns/indexes/FKs once, not replay historical ALTER scripts.
- Supplier credit notes can point to either the ordinary supplier return or direct supplier return. Preserve nullable `direct_supplier_return_id`, its index and FK alongside the original `supplier_return_id`.

**Hard rule:** Do not copy the initial manual 026, 030 or 022 DDL verbatim into the fresh installer. The service's current SQL is the runtime contract; migrations 027/028/031 and manual 032/041 supply the schema evolution that must be merged into one final CREATE TABLE definition.

This source comparison closes the previously open direct-GRN quantity-model question but does not yet complete the full supplier/AP/JPA column reconciliation or TiDB execution testing.


## 3T. Remaining manual migration final-state deltas

Inspected manual 015, 019, 034, 035, 038, 043, 044, 046 and the Razorpay webhook claim/retry scripts. These scripts are not a linear migration chain; their final effects must be merged into the installer.

### Refund request final state

The final `order_refunds` shape includes the provider refund ID as nullable until Razorpay returns it, plus:
- `request_idempotency_key VARCHAR(80)`, unique.
- `receipt VARCHAR(64)`, unique in combination with `razorpay_payment_id`.
- Optional reason and initiating actor.
- Existing unique provider refund ID, order/status and payment lookup indexes, positive amount/status checks and order FK.
The JPA export already contains many final columns, but exact mapping must be compared before emitting DDL. Preserve the independent provider ID and request idempotency constraints.

### Direct procurement final deltas

- Direct GRN and direct supplier return each require `request_fingerprint CHAR(64)` in addition to the idempotency key. Current services reject unverifiable replay requests; do not seed legacy rows or use nullable fingerprints for new records.
- Direct GRN tax/adjustment columns and non-negative checks are migration 043 final-state requirements.
- Supplier landed-cost allocation supports exactly one source per row: either ordinary `goods_receipt_item_id` or `direct_goods_receipt_item_id`, never both/neither. The direct source has a unique bill/source pair and FK. The ordinary source column becomes nullable. Preserve both source paths.
- Direct GRN quantity checks must use the final expected/received/accepted/damaged/missing equation from 028/038.
- Supplier bill rows need direct-GRN location/source links, adjustment totals, bill items and credit-note direct-return linkage as recorded in 3S.

### Razorpay webhook final state

- Webhook event rows require claim token, attempt count, next-attempt time and processing-start time in addition to the base event payload/status/received/processed/error fields.
- The due-work index is `(status, next_attempt_at, received_at)`.
- The retry script's UPDATE of existing RECEIVED/RETRY rows is historical backfill and must not be run on fresh install.
- Review actions are a separate table with FK to webhook events and `(webhook_event_id, created_at)` index. Do not merge operator review history into provider payload fields.

### Inventory costing final state

Manual 046 adds:
- `inventory_balances.average_unit_cost DECIMAL(14,4) NULL` and `cost_initialized TINYINT(1) NOT NULL DEFAULT 0`, with checks preventing negative costs or initialized-without-cost state.
- `stock_movements.unit_cost DECIMAL(14,4) NULL` and `inventory_value_delta DECIMAL(16,2) NULL`, with non-negative optional unit cost.
- Nullable `unit_cost_snapshot DECIMAL(14,4)` plus non-negative checks on POS sale items, POS return items and online order items.
The JPA schema export was generated after application startup/mapping changes and appears to include some migration columns, but each of these five table deltas must be checked individually before adding them. Do not seed average cost as zero or set cost_initialized true: the user requested a fresh business dataset, and there is no legitimate inventory cost until goods are received.

### Report indexes

Manual 015 adds report-supporting composites:
- `pos_sales(location_id,status,created_at,id)`
- `pos_returns(status,created_at,sale_id)`
- `supplier_returns(purchase_order_id,created_at)`
These must be compared with indexes already present in the JPA export and final entity annotations to avoid duplicate indexes.

### TiDB-specific caution

The manual scripts use CHECK constraints, dynamic prepared DDL, MySQL trigger syntax, and migration backfills. Fresh install should contain only static final CREATE TABLE/ALTER statements and explicit technical seeds. It must not replay historical UPDATEs, REGEXP/ROW_NUMBER identity backfills, webhook retry backfills, delivered-order backfills, or cost inference. The actual TiDB cluster must prove CHECK enforcement and transaction/locking behavior before release.


## 3U. JPA export vs manual final-state spot-check: verified table deltas

A direct column/index comparison was run against the supplied UTF-16LE MySQL schema-only export for high-risk manual-migration tables. These are exact observations from that export, not assumptions from the migration inventory.

### Tables already carrying manual migration final columns in the export

- `order_refunds` includes nullable provider refund ID, request idempotency key, receipt, reason, initiator, provider event ID, all three unique constraints (provider ID, request key, payment+receipt), order/status and payment indexes. Do not replay manual 017/019 CREATE/ALTER against this baseline.
- `supplier_bills` includes `location_id`, `direct_goods_receipt_id`, CGST/SGST/IGST, discount, charges, bill type label, idempotency/fingerprint, attachment and supplier/PO indexes. Export does not show a direct-GRN source index, so verify/add the manual 041 index.
- `supplier_payments` includes supplier/bill, method, amount, reference, shift, status, idempotency/fingerprint and bill/date plus supplier/date indexes. Export FK list does not include the shift FK from manual 022; this needs an explicit mapping decision, not a blind ALTER.
- `supplier_bill_landed_cost_allocations` includes nullable ordinary receipt item and nullable direct receipt item columns, ordinary receipt FK/index, supplier bill FK and unique (bill, ordinary item). Export does not show the direct-source unique key, direct-source FK, or exactly-one-source CHECK from manual 035. Those final constraints are missing from the export.
- `supplier_bill_credit_notes` includes direct supplier return ID column, ordinary supplier return ID, idempotency, bill/date index and supplier/bill/ordinary-return FKs. Export does not show the direct-return index or direct-return FK from manual 031/032. Those final constraints are missing from the export.
- `razorpay_settlements`, `razorpay_settlement_entries`, and `razorpay_disputes` contain the manual ledger columns and named unique/secondary indexes. Do not create these tables twice.
- `razorpay_webhook_events` contains claim token and retry columns, unique provider event ID and status/received index. The manual due-work index `(status,next_attempt_at,received_at)` is absent from the export and must be included.
- `inventory_balances` contains nullable average cost and cost-initialized flag. `stock_movements` contains nullable unit cost and inventory value delta. `pos_sale_items`, `pos_return_items` and `order_items` contain nullable cost snapshots. Their check constraints from manual 046 are not all represented in the export; reconcile named checks before installer generation.

### Additional confirmed discrepancy

- Exported `pos_shifts` contains the regular register FK and indexes but does not contain the migration-owned `open_register_id` generated/unique column identified in the earlier mapping review. This is a blocking schema delta; the final installer must include it exactly as current entity/migration semantics require.
- Exported `supplier_payments` has no shift FK despite the manual SQL definition. Confirm whether current entity mapping intentionally omitted it or the export/startup was incomplete before making it a required FK.
- Exported `razorpay_settlement_entries` has only the batch FK, not local order/refund/dispute FKs. This matches the need to preserve unmatched provider entries and nullable local matches; do not add local FKs that prevent retaining unmatched rows.
- Exported `supplier_bill_landed_cost_allocations` lacks the direct-source unique/FK/check trio despite both nullable source columns being present. This must be fixed in the final baseline and covered by allocation-source tests.

### Consequence for installer generation

The JPA export is a useful baseline but not a complete final schema. It cannot be copied as-is, and historical manual scripts cannot be replayed against it. The fresh installer needs a reconciled final DDL that adds only missing final-state deltas, while SQL-only objects are created once. This comparison still needs to be expanded to every exported table and every SQL-owned table; no TiDB execution has occurred.


## 3V. Supplier master, POS integrity and generated-column final state

Reviewed manual 027–029, 033, 036, 037 and 042 against the JPA export and current application schema assumptions.

### Supplier master and AP

- `suppliers` final fields include GSTIN, payment terms, bank name/account name/account number/IFSC and notes. Legacy `supplier_code` and `supplier_name` are nullable; current `phone` is non-null. Existing supplier history is not part of fresh production initialization.
- `supplier_bills` final fields include location, direct-GRN source, tax/adjustment amounts, attachment URL and bill type label. Preserve the supplier invoice uniqueness and idempotency/fingerprint fields.
- Supplier bill direct-GRN lookup index is part of manual 027/041 final state. The JPA export contained the source column but did not show the direct-GRN index.
- Supplier payment method final allowed set is CASH/BANK/UPI/CHEQUE/OTHER. The earlier manual 022 CHECK omits CHEQUE; manual 029 supersedes it. The JPA export does not show named CHECK constraints, so add the final rule only after TiDB CHECK enforcement is tested.
- Supplier bill credit notes may reference the legacy supplier return or direct supplier return. Keep both nullable FK paths and the direct-return index.

### POS return and sale constraints

- `pos_returns.return_type` final values include RETURN, VOID and EXCHANGE. Manual 033 expands the earlier check. Do not use the pre-033 check.
- `pos_sales` total invariant must account for wallet redemption: grand total equals subtotal minus discount minus redeemed wallet amount, with non-negative/range checks. Manual 037 supersedes the earlier 005 check.
- `pos_shifts.open_register_id` is a STORED generated column: CASE when canonical `status='OPEN'` then `register_id` else NULL. Unique key `uk_pos_shifts_one_open_per_register` enforces one open shift per register. This generated column and unique key were not present in the supplied JPA export and must be explicitly restored in the final baseline. Do not replace it with a plain nullable field or derive it from legacy `shift_status`.
- Preserve ordinary `(register_id,status)` index and cashier/opened index.

### TiDB implementation decisions required

- Verify generated STORED column support and unique-index semantics on nullable generated values on the selected TiDB tier before using this shift guard.
- Verify TiDB CHECK enforcement for POS totals, return type and supplier payment method. If unsupported or unenforced, implement equivalent transactional service validation and document the absence of database enforcement; do not leave a false sense of integrity.
- Ensure supplier bill and supplier payment foreign keys match the final source contract. The JPA export omitted the manual supplier-payment shift FK, so confirm whether it is intentionally absent in the current entity mapping or a schema export/startup gap before deciding.

No migration/backfill was executed. These are fresh-schema final-state requirements only.


## 3W. Existing CI evidence and the TiDB validation gap

Inspected `.github/workflows/backend-ci.yml` on main.

Existing automated jobs:
- Maven test/package job on Java 27 using `./mvnw -Pci clean verify`.
- MySQL 8.4 integration/concurrency job using the `*MySql*Test` test pattern.
- Manual migration validation job using MySQL 8.4. It exercises direct-GRN repair idempotence and quantity conversion, POS return type, request fingerprints, landed-cost source column, wallet total CHECK, appointment lock, rate-limit table, checkout/customer identity migrations, webhook review FK/index, invoice sequence behavior, and weighted-average-cost columns.

What this proves:
- Some SQL scripts and backend transactional behavior are exercised against MySQL 8.4.
- It does not prove the JPA export corresponds to a successful, fully initialized application run unless the originating scratch run logs confirm that separately.
- It does not prove TiDB compatibility, CHECK enforcement, generated-column uniqueness, foreign-key behavior, row-lock isolation, or MySQL-specific syntax equivalence.

Required additional CI before production:
1. Add a TiDB-specific integration job using a pinned TiDB version compatible with the selected TiDB Cloud release, or run the suite against a disposable TiDB Cloud test cluster if local container behavior differs.
2. Execute the actual fresh installer on an empty managed MySQL database; assert the exact expected table/column/index/FK/check counts and required singleton seed rows.
3. Start the Spring Boot application with the `prod` profile and `ddl-auto=validate`; require a successful startup and health check.
4. Exercise concurrent open-shift creation, appointment booking mutex, invoice number increments, rate-limit upsert/expiry, inventory reservations, direct GRN confirmation/return, wallet debit/credit, prescription payment, delivery payment idempotency, webhook duplicate/retry/claim, refund reconciliation and settlement refresh.
5. Verify generated `open_register_id` uniqueness and all CHECK constraints with invalid insert/update attempts; a test that merely creates the DDL is insufficient.
6. Run representative report queries with realistic row counts and inspect TiDB EXPLAIN plans.

No CI workflow was changed in this pass and no workflow run was triggered. Existing MySQL CI is not TiDB certification.


## 4A. Production environment template completion

The backend `.env.example` was reconciled against the current base and production Spring properties. It now contains a single non-duplicated key for each documented setting, including:
- Render production profile, TiDB JDBC endpoint/user/password and JWT secret.
- Razorpay live key/webhook secrets, public URL, CORS origin and checkout location code.
- ImageKit private storage credentials and one-time administrator bootstrap variables.
- Optional VAPID, Unsplash and monitoring settings.
- Complete WhatsApp Cloud API token, phone-number ID, webhook verification/App Secret, retry, bill/order/appointment template names and language settings.
- Production rate-limit toggle/trusted-proxy setting and reservation-expiry worker tuning.

The template uses placeholders only; no production secret was added. It explicitly says the checkout location code must be the exact code created through Location Management, and WhatsApp stays disabled until Meta production configuration is complete. The environment file is a reference for Render settings, not a file to upload with secrets or a substitute for setting the values in the provider dashboard.

The Dockerfile is configured for repository-root build context, Java 27 Maven build and non-root Java 27 runtime. Render must not set the backend root directory to `nmk-backend` while using this Dockerfile because its COPY paths are rooted at the repository root.


## 4B. Render client-IP and rate-limit deployment blocker

A production-specific review of `TrustedProxyClientAddressResolver` found an important deployment dependency:
- The resolver only trusts `X-Forwarded-For` when the socket peer matches an explicitly configured `app.rate-limit.trusted-proxies` CIDR. If the list is empty, it correctly falls back to the socket peer rather than trusting a caller-controlled header.
- Render documents that public web-service traffic passes through Cloudflare and Render load balancers; the app sees a proxy address by default, and Render advises using `X-Forwarded-For` to obtain the client address. Render also documents Cloudflare's edge layer and forwarded request metadata.
- Therefore, deploying with the current empty trusted-proxy list is safe against spoofing but can collapse all public visitors into one shared rate-limit bucket. Conversely, blindly trusting the leftmost `X-Forwarded-For` value is unsafe because callers may supply a forged chain.

Required before production:
1. Confirm the actual inbound header behavior on a non-production Render staging service using requests with and without caller-supplied `X-Forwarded-For`; record socket peer, full XFF chain, `CF-Connecting-IP` and `CF-Ray`.
2. Choose a resolver strategy that trusts only a value demonstrably set/sanitized by Render's public ingress. Do not trust arbitrary XFF or a custom header from private-network callers.
3. Add unit tests for forged/multiple XFF headers, trusted proxy hops, missing/malformed headers and direct/private-network requests.
4. Confirm different real clients map to distinct rate-limit keys and that one client cannot choose another client's bucket.
5. Keep rate limiting enabled. Do not disable abuse protection to avoid resolving this.

The Render article `How Render handles DDoS attacks` says public ingress passes through Cloudflare/Render proxies and recommends XFF rather than the socket address. The Render PocketBase deployment article further warns that public Cloudflare headers must not be trusted on private-network paths merely because a header is present. Apply the same trust-boundary discipline to NMK's resolver. This is not resolved by the empty environment placeholder and remains a production acceptance gate.


## 4C. Frontend Vercel contract verified against frontend main

Inspected `Elavarasany/test3` main:
- Vite 8 + React 19 frontend; npm lockfile present.
- Build command: `npm run build`; output directory: `dist`.
- Vercel project root: repository root.
- Production environment variable: `VITE_API_BASE_URL=https://<render-backend-host>/api` (must include the trailing `/api` path segment).
- Vite embeds this value at build time. Changing it requires a new Vercel build/deploy.
- Vercel deployment branch: `main`.
- Existing `vercel.json` SPA rewrite routes all paths to `/index.html`, supporting BrowserRouter deep links and refreshes.
- Frontend README requires backend CORS to allow the exact Vercel origin; do not use wildcard origins with admin credentials.
- Vite 8 README requires Node.js 20.19+ or 22.12+. Pin the Vercel project to Node 22 (or a compatible newer supported release) rather than relying on an unspecified default.

Deployment acceptance:
1. Build succeeds from clean `npm ci`.
2. Set Vercel Production `VITE_API_BASE_URL` to the actual Render HTTPS API origin plus `/api`.
3. Set backend `APP_CORS_ALLOWED_ORIGINS` to the exact deployed Vercel origin.
4. Test login, POS, customer pages and online storefront; verify direct refresh on nested admin/storefront routes.
5. Confirm no backend secret is placed in any `VITE_*` variable; Vite variables are public in the browser bundle.

No Vercel project was created and no frontend build was run in this pass.


## 4D. Historical TiDB Cloud constraint research — superseded by managed MySQL decision

The current TiDB Cloud documentation materially changes how the schema plan must treat constraints:

- TiDB CHECK constraints are disabled by default. The cluster must have `tidb_enable_check_constraint=ON`; when enabled, invalid writes are rejected. TiDB also documents a silent-omission case when adding a CHECK in the same ALTER statement as a column addition. The installer must create/add CHECK constraints in separate statements and then prove enforcement with invalid writes.
- TiDB documents FOREIGN KEY support as experimental (available from v6.6 with the feature enabled by default) and explicitly says it is not recommended for production because of potential performance issues, especially at larger data volumes. NMK currently has many JPA and SQL-owned FK relationships. A production design cannot casually assume MySQL-grade FK enforcement/performance on TiDB.
- TiDB does not support triggers, so manual 016 audit immutability triggers are unavailable.
- TiDB supports generated columns, but the POS open-register generated unique guard still needs direct verification on the chosen tier.
- TiDB's MySQL compatibility page lists additional differences in built-ins, DDL, auto-increment allocation and query-plan behavior; the runtime SQL compatibility suite remains mandatory.

**Production decision required:** before declaring TiDB Cloud acceptable for NMK's transactional POS database, run a focused proof-of-compatibility on the exact selected tier/version:
1. Confirm whether `tidb_enable_check_constraint` can be enabled and persists across cluster maintenance.
2. Confirm TiDB FK feature setting, semantics, delete/update behavior, transaction/locking impact and Cloud tier limitations.
3. Benchmark high-contention POS/inventory/return/payment workloads with FKs enabled.
4. Decide whether experimental FKs are acceptable for this production business. If not, either redesign every FK as application-enforced integrity (a large change with orphan-prevention/concurrency tests) or choose a production MySQL-compatible managed database with mature FK/trigger behavior.
5. Do not silently disable FKs or CHECK constraints and describe the schema as equivalent to MySQL.

This is a genuine architecture gate, not a small SQL syntax issue. The prior plan selected TiDB Cloud, but selection alone does not establish that its experimental FK implementation is appropriate for this POS workload.

Official documentation reviewed: TiDB Cloud MySQL Compatibility, Constraints, Database Schema, and TLS connection guides. See the TiDB Cloud docs for the current cluster version/tier before making the final decision.


## 4E. WhatsApp inbound customer-message flow is not implemented end to end

The current `WhatsAppWebhookController` was inspected directly:
- GET `/api/whatsapp/webhook` supports Meta subscription verification using the configured verify token.
- POST `/api/whatsapp/webhook` validates `X-Hub-Signature-256` with HMAC-SHA256 and the Meta App Secret.
- It iterates webhook `statuses` and updates POS invoice / online order / appointment outgoing-message delivery states.
- It does not iterate or persist the incoming `messages` array. A customer can send a message to the Meta number and Meta can deliver a valid signed webhook, but the application currently ignores the message content.
- There is no inbound-message table, deduplication key, inbox API, admin UI, reply flow or message-type handling in the current implementation.

This is an explicit production blocker because the requested WhatsApp scope includes receiving customer messages as with the existing Meta test number. Existing prior decisions do not specify where staff should see messages, which inbound message types must be supported, or whether the business must reply from NMK POS/admin. Do not silently invent those workflows.

Required completion scope:
1. Persist inbound messages idempotently by Meta message ID, separate from outgoing outboxes and delivery status records.
2. Parse supported Meta message types with safe handling for unsupported/media messages; do not store access tokens or unfiltered full webhook payloads.
3. Provide staff-visible retrieval and message status/assignment behavior in the agreed admin/POS location.
4. Implement reply sending through the existing WhatsApp Cloud API configuration and track outbound message IDs/statuses.
5. Test duplicate webhook delivery, signature rejection, text/media payloads, status events, and customer-to-NMK / NMK-to-customer round trips using the Meta test number before switching to the permanent business number.

Backend signature verification and outgoing delivery-status handling already exist; incoming customer conversation handling does not. The inbound feature cannot be marked complete by merely enabling `WHATSAPP_ENABLED`.


## 3X. Additional FK omissions found in the JPA export

The source migration definitions were compared with the JPA-exported CREATE TABLE blocks for online WhatsApp and supplier AP tables. Several columns exist in the export without their manual migration foreign keys:

- `online_order_whatsapp_outbox.order_id` exists and its event-key/due indexes are present, but the exported CREATE TABLE has no FK to `customer_orders(id)`. V39 explicitly creates `fk_online_order_whatsapp_order`; restore it in the final schema if the TiDB FK decision permits.
- `supplier_bills.location_id` and `direct_goods_receipt_id` exist in the export, but the export does not show V27's location and direct-GRN foreign keys. Restore both final FKs, plus the direct-GRN lookup index if absent.
- `supplier_payments.shift_id` exists in the export but the export does not show manual 022's shift FK. This remains a mapping decision to resolve: verify whether current application intentionally allows supplier payments without a shift relationship or whether the export is incomplete. Do not silently invent a required FK.
- `supplier_bill_landed_cost_allocations.direct_goods_receipt_item_id` exists, but the direct source FK, unique bill/direct-item key and exactly-one-source CHECK from manual 035 are absent.
- `supplier_bill_credit_notes.direct_supplier_return_id` exists, but manual 031/032 direct-return FK and index are absent.

The fresh baseline must compare not only column names but each named FK and supporting index. These are additional final-state deltas; do not re-run the original ALTER scripts over the JPA export.


## 4F. Production database decision — managed MySQL (supersedes the TiDB proposal)

The owner selected the recommendation to use a managed MySQL database rather than TiDB Cloud for NMK production. This is the active architecture decision. The earlier TiDB sections in this document are retained as historical compatibility research; their TiDB-specific blockers are not requirements for the selected production database.

### Target database contract
- Use a provider-managed MySQL 8.4 LTS instance, with mature InnoDB foreign-key and CHECK-constraint enforcement and native trigger support.
- Require TLS with certificate and hostname verification (sslMode=VERIFY_IDENTITY) from Render. Do not use useSSL=false, allowPublicKeyRetrieval=true, or a trust-all mode in production.
- Use a dedicated production database/schema and a least-privilege application user. Keep administrative credentials separate from the runtime user.
- Restrict inbound database access to the Render service's verified outbound IP range or a provider-supported private networking arrangement. Do not expose MySQL publicly to all IPs.
- Enable automated backups and point-in-time recovery where offered; record retention and perform a restore rehearsal before launch.
- Pin and record the actual MySQL server version and provider plan. Do not silently accept a provider's default version.
- Prefer a provider/region/network combination with stable connectivity from Render. The exact vendor, region, price tier, backup retention and network method remain unprovisioned decisions; no account or service has been created.

### Schema and migration implications
1. Build one clean-install baseline from the reconciled JPA export, final Flyway/manual SQL state, and runtime JDBC dependencies. Do not replay the legacy migration chain blindly.
2. Preserve the final MySQL foreign keys, CHECK constraints, generated-column uniqueness guard, and the audit-chain UPDATE/DELETE protection triggers where the source migrations require them.
3. The audit-chain tables already exist in the JPA export. The installer must add the MySQL triggers exactly once and verify that direct UPDATE and DELETE attempts are rejected for protected audit rows.
4. Include all SQL-only runtime tables and exact final columns/indexes, including rate-limit buckets, invoice sequences, customer wallet, WhatsApp consent/outboxes, appointment lock/outbox, admin notifications/push subscriptions, prescription orders/payments/history, delivery orders/history/payment idempotency, direct GRN/returns, supplier bill items, wastage and operating expenses.
5. Restore migration-owned foreign keys and indexes missing from the Hibernate export, after checking referenced-column types, delete/update actions and supporting indexes.
6. Keep the baseline schema-only. The only business account is created by the secure environment-driven admin bootstrap. Seed only required technical singleton rows; do not seed location, register, products, customers, suppliers, stock, sales or other business data.
7. Validate the complete baseline against an empty disposable MySQL 8.4 database, then start with the production profile (ddl-auto=validate, Flyway disabled) and exercise the critical transaction paths.

### Render JDBC configuration
Use the provider's verified hostname, port (normally 3306), database name, username and password. A representative Connector/J URL is:

jdbc:mysql://<managed-mysql-host>:3306/nmk_opticals?sslMode=VERIFY_IDENTITY

The provider may require additional documented parameters or a CA truststore. Add only provider-required settings after testing certificate/hostname validation. Never copy the TiDB port, username-prefix convention or cluster-specific TLS instructions into the MySQL connection.

### Release gates for the selected database
- [ ] Select a managed MySQL 8.4 provider, region, plan and network access method.
- [ ] Create a disposable non-production MySQL 8.4 instance for installer rehearsal (not production).
- [ ] Complete the fresh schema installer and validate all expected tables, columns, indexes, FKs, CHECK constraints, generated columns and triggers.
- [ ] Run invalid-write tests proving critical CHECK/FK/trigger rules are enforced.
- [ ] Run transaction/concurrency tests for checkout reservations, inventory, shifts, invoice numbering, wallets, direct procurement, refunds, prescription payments, delivery payments and webhook idempotency.
- [ ] Verify Render-to-MySQL TLS hostname validation, IP allowlisting, connection pool limits, backups and restore.
- [ ] Do not provision production or deploy until explicitly approved.

**Current status:** architecture decision updated; provider not yet chosen or provisioned; no database has been created; no SQL has been run against production; no deployment has occurred.


## 3Y. Final runtime persistence pass — Razorpay, audit chain and eye-test JDBC

Reviewed the current `main` implementations of `RazorpayWebhookService`, refund request/initiation/reconciliation, settlement persistence, dispute reconciliation, `AdminAuditEventService`, `PosInvoiceNumberService`, and `PosEyeTestAppointmentController`. This closes the previously named service-family inspection gap for those code paths; it does not replace a full DDL parser or database execution.

### Razorpay persistence contracts
- Webhook intake persists signed/validated events through `RazorpayWebhookEventRepository`, uses `saveAndFlush` to surface duplicate event IDs, and schedules due/stale event processing through repository queries. The fresh baseline must include the full current webhook entity fields, unique provider event ID, claim/retry fields and due-work indexes; webhook delivery is at-least-once, so uniqueness and claim-state transitions are integrity requirements.
- Refund requests use `OrderRepository.findByIdForUpdate` and `OrderRefundRepository` row-locking lookups for request idempotency, payment/receipt and provider refund ID. Refund creation and order refund status updates occur in one transaction. Keep the unique request-idempotency key, provider refund ID/receipt uniqueness, order FK, amount/status fields and lookup indexes. Do not make provider calls inside the DB transaction as a substitute for the idempotency record.
- Refund reconciliation locks the local order and refund rows, handles provider events and API rejection, and updates `customer_orders` refund/payment state from the accumulated refund ledger. Preserve the final `order_refunds` unique keys and status/payment/receipt indexes. Existing export coverage of the table does not prove every migration-owned index/FK is present.
- Settlement persistence uses `RazorpaySettlementRepository`, `RazorpaySettlementEntryRepository`, and the order/refund/dispute repositories. It locks an existing settlement and its provider entity rows before reconciliation, stores unmatched provider rows, and records match status plus local order/refund/dispute references. Keep provider settlement ID unique and entry uniqueness on settlement + provider entity + entry type. Provider rows must not require a local order/refund/dispute FK because unmatched rows are intentionally retained for manual review.
- Dispute reconciliation locks by provider dispute ID and local payment/order, enforces event ordering/idempotency, and persists provider event metadata and local match results. Keep provider dispute ID unique and preserve payment/order lookup indexes. The JPA export already contains the dispute table; verify the complete entity mapping and indexes in the baseline.

### Admin audit chain
- `AdminAuditEventService.append` runs in `REQUIRES_NEW`, locks singleton `admin_audit_chain_state` row ID 1, computes a SHA-256 chained event hash, inserts the event, and advances the chain checkpoint in the same transaction.
- The fresh schema must seed only the technical chain-state singleton with the documented genesis hash and null last-event ID. Do not seed audit events. Include MySQL UPDATE/DELETE rejection triggers from manual 016 and test that the runtime database user cannot mutate or delete an existing audit event. The hash-chain verification endpoint detects altered links/content but does not replace the database triggers.

### Eye-test JDBC contract
- `PosEyeTestAppointmentController` writes to SQL-only `pos_eye_test_appointments` through `JdbcTemplate`, including location, visitor identity/contact, optional demographics/address, appointment type/date/time, status, examiner, JSON power readings, remarks, creator and timestamps. It reads the inserted row back and serves paginated history/detail from the same table.
- Keep the final V49/V50 table columns and location FK plus phone/date and location/date indexes. The current controller still persists `appointment_type` and `status`; do not remove these database columns as part of the fresh schema merely because the UI may later hide or simplify those fields. No visitor/history rows are seeded.

### Invoice numbering
- `PosInvoiceNumberService` uses an insert-if-absent for the financial-year counter, then an atomic `UPDATE last_number = last_number + 1`, followed by a read. The table starts empty; the service creates the active financial-year row on first use. Keep the financial-year primary key and non-negative counter CHECK. Concurrent increments must be tested against the selected managed MySQL service.

### Remaining verification boundary
- These services use Spring Data JPA repositories for most Razorpay persistence rather than ad-hoc JDBC DDL. Their repository `@Lock` queries, generated SQL, unique constraints and transaction behavior still require runtime concurrency tests.
- No MySQL server, Maven build, Docker build, or application test was run in this pass. The managed MySQL fresh-install baseline is still not authored or validated; production remains blocked.


## 3Z. Fresh-install migration semantics — V32–V58 final-state pass

Reviewed the source SQL for V32–V58 and separated final schema requirements from historical data transformations. This section is the fresh-install contract; it is not an instruction to execute these migration files sequentially on an empty database.

### SQL-owned tables and final schema requirements
- **Customer wallet (V32):** `customer_wallet_accounts` keyed by `customer_key`, non-negative balance CHECK and update timestamp; `customer_wallet_transactions` with unique reference key, customer/time index and nullable sale FK. `pos_sales.wallet_amount_earned` and `wallet_amount_redeemed` are already in the Hibernate export. Start both wallet tables empty.
- **WhatsApp POS invoice (V33 + V35):** `whatsapp_customer_consents` keyed by customer key, phone index and consent metadata; `whatsapp_bill_outbox` unique by sale and provider message ID, sale FK, due-dispatch index, attempts/status timestamps, and V35 `invoice_image MEDIUMBLOB NULL` plus `invoice_image_content_type VARCHAR(40) NULL`. No consent or outbox rows are seeded.
- **Admin notifications (V48):** `admin_notifications` with unread/created indexes; `admin_push_subscriptions` with unique endpoint hash and admin lookup index. No notification/subscription rows are seeded.
- **Eye-test history (V49 + V50):** retain the complete SQL table, including optional visitor demographics/address, `appointment_type`, status, examiner, power readings, creator/timestamps, location FK and phone/date + location/date indexes. Current JDBC controller still reads/writes status and appointment type. No eye-test rows are seeded.
- **Prescription orders (V51–V54):** three tables with order number and idempotency uniqueness, location/sale FKs, payment/order/status-history relationships, row versioning and final status/amount checks. Final payment fields include nullable `tendered_amount`, non-null `change_amount DEFAULT 0`, and payment types `ADVANCE`, `DELIVERY`, `REFUND`; preserve the V54 delivered-order exception in the final amount CHECK. Fresh schema must not run the V53 legacy-row update or V54 data backfill.
- **Delivery tracking (V55 + V56):** `pos_delivery_orders`, `pos_sale_payment_idempotency`, and `pos_delivery_order_status_history`, with unique order number/sale and idempotency key, sale/payment/location/history FKs and final status/amount checks. V56's `INSERT ... SELECT` backfill of already-delivered prescription orders is historical only and must be omitted for a fresh database.
- **Wastage and expenses (V57 + V58):** include both live reporting tables, unique idempotency/number keys, location/product/variant FKs, reason/category/payment CHECKs, date/report indexes and nullable cost snapshot. No rows or artificial cost snapshots are seeded.
- **Appointment mutex (V41 + V43):** create `appointment_booking_lock` and insert exactly `(id=1)`. The current `AppointmentController` performs `INSERT IGNORE INTO appointment_booking_lock (id) VALUES (1)` and then `SELECT id ... FOR UPDATE`; it does not read or update a `lock_version` column. The V41/V43 table definition is therefore aligned with the current lock SQL. Verify singleton CHECK or equivalent constraint if one is added to the fresh baseline.
- **Customer identity (V37 + V38):** keep registry uniqueness on `customer_id`, format CHECK `^NMK-[0-9]{4}$`, and sequence range CHECK. Seed sequence exactly `(id=1,next_value=1)`. Omit the V37 historical registry population and both `customer_orders`/`pos_sales` backfills. The JPA export already includes registry/sequence tables and public ID columns; compare and add missing indexes/checks only once.
- **Online order WhatsApp (V39):** include the separate `online_order_whatsapp_outbox` table, unique event key, due-dispatch index, provider/order fields and FK to `customer_orders`; retain `customer_orders.tracking_number VARCHAR(2048)`, `whatsapp_opt_in`, and `shipped_at` final shape already present in the JPA export. This is distinct from POS invoice, appointment and generic online-order outboxes.
- **Appointment WhatsApp (V40):** include `appointment_whatsapp_outbox` with unique event key, due and provider-message indexes, appointment FK and template parameters including the fourth parameter added by V44. `appointments.whatsapp_opt_in` is already present in the JPA export.
- **Online checkout idempotency (V36):** keep nullable checkout idempotency key/fingerprint and unique key on `customer_orders.checkout_idempotency_key`; the Hibernate export already contains both columns. Ensure the unique index exists exactly once.

### Historical migration operations deliberately excluded
- V37's `ROW_NUMBER()` registry population and order/POS public-ID updates; a new shop must not inherit test customer IDs.
- V53's `LEGACY-PRESCRIPTION-*` idempotency backfill; there are no old prescription orders in the fresh database.
- V54's update of delivered prescription advance totals; no historical delivered orders exist.
- V56's delivered prescription sale conversion and status-history insertion; no historical sales exist.
- V32's `ALTER TABLE pos_sales` wallet columns, V36/V39 changes to `customer_orders`, V40's appointment opt-in column, V50 eye-test visitor columns, V52–V54 prescription alterations, and V44 WhatsApp parameter alteration must be represented directly in each table's final CREATE definition, not replayed as ALTERs after the JPA export.

### Required fresh-install technical seed set
1. `admin_audit_chain_state`: `(id=1, last_event_id=NULL, last_hash=64 zero hex characters)`.
2. `customer_identity_sequence`: `(id=1, next_value=1)`.
3. `appointment_booking_lock`: `(id=1)`.
4. No `pos_invoice_sequences` row; the service creates the financial-year row lazily.
5. No rate-limit buckets, wallet accounts/transactions, consent/outbox records, admin notifications/subscriptions, eye-test records, prescription orders/payments/history, delivery records, wastage or expense rows.
6. No administrator SQL insert; bootstrap through the existing environment-driven BCrypt initializer. No location, register, products, suppliers, customers, stock, purchase orders, appointments, sales or payment data.

### New blockers identified while reconciling source DDL
- V37/V38 registry schema must retain the identity format and sequence checks even though the JPA schema export did not contain every SQL-only CHECK. Fresh install must create these constraints directly.
- V51's initial prescription-payment CHECK is superseded by V52; the installer must use only the final allowed payment types. V54 similarly supersedes the original prescription amount CHECK.
- V56 is named as a backfill migration but also creates the delivery status-history table. The fresh baseline must create that table without executing the backfill statements.
- V35 is required for the final WhatsApp invoice image payload; creating only the V33 outbox definition would leave the active invoice-image feature without its columns.

**Validation status:** source SQL reviewed and final-state requirements recorded. No MySQL execution, DDL parser run, installer generation, Maven build or integration test has occurred yet. The next implementation step is to assemble the reconciled final CREATE TABLE definitions and triggers into one clean-install artifact, then execute it against an empty disposable MySQL 8.4 database.


## 3AA. Appointment lock and wallet transaction cross-check correction

A targeted re-read of the current `AppointmentController`, `CustomerIdentityService`, `PosCheckoutService`, and `ApiRateLimitService` corrected one earlier audit note: the current appointment mutex contract uses only `appointment_booking_lock.id`. It inserts singleton ID 1 if absent and selects that row `FOR UPDATE`; it does not use a `lock_version` column. Therefore the V41/V43 DDL is not missing that field, and the fresh seed is `(id=1)` only. The earlier lock-version mismatch statement in section 3Z has been removed.

The same source pass confirms:
- `CustomerIdentityService` inserts `(1,1)` only if absent, locks the sequence row `FOR UPDATE`, increments `next_value`, then inserts the registry record. No registry history backfill belongs in a fresh database.
- `PosCheckoutService` creates/locks a wallet account using `INSERT ... ON DUPLICATE KEY UPDATE` then `SELECT ... FOR UPDATE`; it updates the account and writes earn/redeem ledger rows in the checkout transaction. The unique reference key is the idempotency barrier; account and ledger changes must be atomic.
- `ApiRateLimitService` uses an upsert that increments `request_count`, reads the bucket, and performs bounded cleanup with `DELETE ... LIMIT 1000`. Keep the primary bucket key and expiry index; test this exact SQL against the selected managed MySQL version.
- `AppointmentController` uses `INSERT IGNORE` and row locking on the singleton mutex to serialize competing bookings. Keep the primary key and test concurrent same-slot requests.

No database or application tests were run; these are source-level contract confirmations only.


## 3AA. Fresh-install schema package implementation (2026-12-18)

A first implementation of the clean-install schema candidate is now committed under
`nmk-backend/src/main/resources/db/fresh-install/`:

1. `001-jpa-owned-tables.sql` — 50 JPA-exported tables.
2. `002-sql-owned-foundation-tables.sql` — 7 SQL-owned infrastructure/direct-procurement tables.
3. `003-sql-owned-feature-tables.sql` — 17 SQL-owned feature tables plus only the appointment-lock and customer-identity sequence singleton rows.
4. `004-final-state-deltas.sql` — final-state columns, constraints, indexes, foreign keys, audit-chain sentinel and append-only triggers.
5. `README.md` — execution order and approval gates.

Static source reconciliation currently identifies 74 unique table definitions, with no duplicate table definitions, no missing ALTER targets, and no duplicate added columns against the extracted table definitions. This is not an execution test.

**Release gate remains blocked:** no MySQL 8.4 rehearsal, production-profile Hibernate validation, backend CI run, or feature integration test has been completed. Do not run this package against an existing database. It is intended only for a brand-new empty schema and must be rehearsed on disposable MySQL 8.4 before production use. The SQL intentionally excludes legacy data backfills and all business/demo data.
