# NMK Opticals — TiDB Cloud + Render + Vercel deployment plan

**Status: NOT READY FOR PRODUCTION DEPLOYMENT.** This is the current implementation and verification plan, not permission to provision services, run production SQL, or deploy.

## 1. Agreed scope
- Frontend: Vercel.
- Backend: Render Docker web service, Java 27.
- Database: TiDB Cloud, MySQL-compatible.
- Start with provider HTTPS subdomains; no custom domain has been selected.
- Use a completely fresh production database. Do not copy local/test customers, orders, sales, payments, suppliers, products, or stock.
- Initial data is limited to the owner administrator. Create the first store location and its `MAIN` register manually through the admin UI after login, before enabling online checkout. Products, suppliers, variants, and opening stock are entered and reconciled manually later.
- No service has been provisioned and no production database has been accessed.

## 2. Verified backend behavior
- The production profile requires SPRING_DATASOURCE_URL, SPRING_DATASOURCE_USERNAME, SPRING_DATASOURCE_PASSWORD, APP_PUBLIC_URL, INVENTORY_CHECKOUT_LOCATION_CODE, IMAGEKIT_URL_ENDPOINT, IMAGEKIT_PRIVATE_KEY, and APP_CORS_ALLOWED_ORIGINS.
- The base application configuration also requires JWT_SECRET and the three Razorpay values: RAZORPAY_KEY_ID, RAZORPAY_KEY_SECRET, and RAZORPAY_WEBHOOK_SECRET.
- Production uses Hibernate validate and disables Flyway. The running service will not create or migrate a fresh schema.
- AdminDataInitializer creates the initial admin only when both bootstrap variables are present and that username does not already exist. Passwords are BCrypt-encoded. The production profile now refuses to start a fresh database with no admin if bootstrap credentials are missing, and requires a bootstrap password of at least 16 characters. Remove ADMIN_BOOTSTRAP_USERNAME and ADMIN_BOOTSTRAP_PASSWORD immediately after verifying the first login.
- website-images.bootstrap.enabled=false in the production profile, so demo placeholder website-image records are not seeded.
- Prescription uploads use ImageKit, not Cloudinary. The backend validates JPG/PNG/WEBP/PDF signatures, limits files to 5 MB, uploads private assets, verifies the returned asset metadata with an HMAC proof, and generates a signed five-minute download URL.

## 3. Why the current SQL is not a fresh-database installer
The repository has two different schema mechanisms:
1. Versioned Flyway scripts V25 through V58 (33 files; V28 is absent). These are compatibility migrations for an existing schema, not a complete empty-database baseline.
2. A manual SQL directory containing numbered scripts and special webhook scripts. Production does not execute these automatically.

The current runbook's Path A starts by altering pre-existing products, customer_orders, and order_items tables. Path B is a narrowly defined reconciliation for one partially migrated staging schema. Neither is a clean TiDB bootstrap path.

Do not run every manual script in numeric order. Several files are alternatives or repair scripts, there are duplicate numeric prefixes (017 and 028), and some scripts assume columns or tables created by Hibernate or earlier SQL. For example:
- The Admin entity already maps role, enabled, and admin_location_assignments; blindly applying manual 006 or the corresponding table script after Hibernate schema creation can duplicate schema objects.
- Inventory, POS, audit, supplier, and webhook entities overlap with objects created by manual SQL.
- 032 and 038 are repair paths for partially applied direct-procurement schema, not first-install migrations.
- 023 and 024 explicitly warn that their columns may already exist in a fresh schema or after earlier scripts.
- 016 creates the audit tables and MySQL triggers; it is not TiDB-compatible as written.

### Required fresh-schema work before creating production TiDB
1. Generate a schema snapshot from the exact current JPA entity mappings on a disposable database using the exact Java 27/Spring Boot dependency set.
2. Compare that snapshot against all current manual SQL and versioned migrations.
3. Produce one ordered, versioned fresh-install baseline that creates every required JPA table/column plus SQL-only tables, indexes, constraints, and seed rows exactly once.
4. Separate schema creation from business-data initialization. The only initial business rows should be the approved administrator and store configuration; no product, supplier, customer, sales, or stock rows.
5. Create a TiDB-specific audit-chain migration that does not use triggers, and review the enforcement trade-off.
6. Execute the complete baseline on a disposable TiDB cluster of the exact intended plan/version. Then start the app with SPRING_PROFILES_ACTIVE=prod and verify Hibernate validation, startup, login, health, and critical database-backed flows.
7. Add TiDB integration/concurrency coverage. The existing MySQL 8.4 CI suite is not evidence of TiDB compatibility.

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
2. **Production intentionally creates no schema.** The base and production profiles disable Flyway; production sets Hibernate `ddl-auto=validate`. An empty TiDB database will therefore not be initialized by starting the service.
3. **JPA alone is not the complete application schema.** The 49 entity classes cover mapped tables, but migration-only tables and columns are also used by application features. The manual SQL directory includes additional repairs and alternative/conditional scripts; it is not a safe ordered installer.
4. **MySQL trigger dependency is incompatible with TiDB.** Manual SQL 016 installs UPDATE/DELETE rejection triggers for the admin audit chain. TiDB does not support these triggers. The application hash-chain tables and transaction logic do not, by themselves, prove database-enforced append-only protection. A TiDB-compatible control and its threat model must be designed and tested before claiming equivalent tamper resistance.
5. **Rate limiting has a hard schema prerequisite.** Production enables database-backed rate limiting by default, while its bucket table is created by manual SQL 018. A fresh baseline must include the table and verify the CHECK constraint behavior on the selected TiDB tier.
6. **Some migrations contain data transformations.** V56 backfills delivered prescription sales into delivery tracking. It should be reviewed as a migration with an empty-database no-op expectation and a populated-upgrade test; do not treat it as a substitute for creating the prerequisite tables.
7. **TiDB CHECK enforcement is a deployment gate.** Several scripts rely on CHECK constraints for amounts, quantities, statuses, and singleton rows. Verify TiDB CHECK enforcement is enabled and that representative invalid writes are rejected. If the chosen tier/configuration cannot enforce a required invariant, implement and test an explicit alternative before launch.

### Required next engineering step: authoritative Hibernate schema export

Generate the JPA DDL from the exact current source, Java 27, Spring Boot/Hibernate dependency versions, and mapping annotations using an isolated disposable MySQL-compatible scratch database or Hibernate schema-generation output. Never point schema-generation/create mode at the local manual-test database or any production database.

Then reconcile that generated DDL against:
- every Flyway migration V25–V58 (including the missing V28 version and all dependencies);
- all manual SQL files, classifying each as required fresh-install DDL, upgrade-only repair, historical alternative, data backfill, or obsolete;
- SQL-only tables and columns referenced by JDBC/native queries, scheduled jobs, and services;
- foreign keys, indexes, unique constraints, check constraints, and TiDB unsupported features.

Only after reconciliation should a single versioned fresh-install baseline be authored. Test it from an empty disposable TiDB database, start the backend with the production profile and Hibernate validation, then run application integration/concurrency tests. A MySQL-only successful test is not TiDB validation.

## 4. TiDB-specific compatibility gates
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
- [ ] Complete and review the fresh TiDB schema baseline.
- [ ] Resolve the TiDB trigger/CHECK-constraint compatibility items.
- [ ] Rehearse the complete schema and seed process on a disposable TiDB cluster.
- [ ] Verify production-profile Hibernate validation against that database.
- [ ] Build and run the Docker image; verify /actuator/health.
- [ ] Confirm Render-to-TiDB TLS, IP allowlist, connection limits, backups, and a tested restore.
- [ ] Configure live Razorpay credentials/webhook and verify success, failure, abandoned checkout, and reconciliation behavior.
- [ ] Complete WhatsApp incoming customer-message handling; it is not production-ready merely because outgoing bill delivery exists.
- [ ] Complete prescription private-storage verification and browser acceptance.
- [ ] Run the full POS, online checkout, inventory, procurement, returns, reports, permissions, and payment acceptance suite on staging.
- [ ] Obtain explicit owner approval before provisioning or deploying production services.

No database has been created, no SQL has been executed against production, and no service has been deployed.
