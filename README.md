# NMK Opticals backend

Spring Boot backend for the NMK Opticals customer website, administration portal and in-store POS.

## Project location

The Maven project is in `nmk-backend/`. Run Maven commands from that directory.

## Runtime requirements

- Java 27 (as configured in `nmk-backend/pom.xml`).
- MySQL 8 for local manual testing.
- TiDB Cloud Starter (MySQL-compatible protocol) for the current production database.
- Maven 3.9+ (or the included Maven Wrapper).

## Local development

1. Start MySQL and create the local database `nmk_pos_manual_test`.
2. Configure the environment variables used by `nmk-backend/src/main/resources/application.properties` (database username/password, JWT secret, Razorpay test credentials, and ImageKit credentials if uploads are tested). Never commit secrets.
3. Explicitly set `SPRING_PROFILES_ACTIVE=local` in the IDE run configuration or shell.
4. Run from `nmk-backend/`:

   ```powershell
   .\mvnw.cmd spring-boot:run
   ```

The local profile uses Hibernate `ddl-auto=update` for the isolated manual-test database only. It does not run SQL-only scripts or replace a reviewed migration process. Read [LOCAL-DATABASE-SETUP.md](nmk-backend/LOCAL-DATABASE-SETUP.md).

## Production safety

- Set `SPRING_PROFILES_ACTIVE=prod` explicitly in the deployment environment.
- The base configuration no longer defaults to the local profile. Without an explicit profile, Hibernate uses `validate`, not `update`.
- Production uses `ddl-auto=validate`; use the reviewed TiDB fresh-install SQL package and restricted runtime account; Hibernate validates the imported schema and never creates it.
- Configure `APP_CORS_ALLOWED_ORIGINS` with exact HTTPS frontend origins.
- Keep database credentials, JWT secret, Razorpay keys/webhook secret and ImageKit private key in hosting secrets.
- Production TiDB schema `nmk_opticals` currently contains 74 tables and 85 foreign keys. The restricted `g6v92PkhnrfLjNH.nmk_app` account has been granted table-level access. Complete Render connectivity/startup validation before enabling the frontend.

## Important release limitations

The POS API documentation records current limitations around GST tax invoices, external payment verification/refunds and migration prerequisites. Do not present the current POS receipt as a compliant GST tax invoice.
