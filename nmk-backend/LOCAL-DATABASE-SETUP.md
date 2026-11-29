# Local MySQL database setup

## Automatic schema management

The backend does **not** default to the `local` profile. Select `local` explicitly for development. With no active profile, the base configuration uses Hibernate `validate`, not automatic schema updates.

The local profile uses two complementary mechanisms:

1. **Flyway** applies versioned compatibility migrations from `src/main/resources/db/migration` before Hibernate starts.
2. **Hibernate `ddl-auto=update`** creates missing JPA entity tables and adds missing mapped columns/indexes while retaining existing rows and tables.

The local Flyway configuration uses baseline version `24`. For an existing non-empty manual-test database without a Flyway history table, Flyway records the existing schema as baseline 24 and applies migration V25. This prevents the old manual scripts 001–024 from being replayed against an already-populated database.

The current V25 migration makes the legacy `pos_registers.register_name` column nullable when that column exists. The canonical entity and migration 007 use `name`.

## Local prerequisites

1. Start your local MySQL server.
2. Create the database if it does not already exist:

   ```sql
   CREATE DATABASE nmk_pos_manual_test
     CHARACTER SET utf8mb4
     COLLATE utf8mb4_0900_ai_ci;
   ```

3. Configure the local environment variables required by `application.properties` (database password, JWT secret and payment test credentials). Do not commit real secrets.
4. Set `SPRING_PROFILES_ACTIVE=local` in your IDE run configuration or process environment.
5. Start the backend. Flyway runs first; Hibernate then updates JPA-mapped tables.

## Important limits

- Hibernate only manages schema represented by JPA entities and their mappings. It does not create database objects that exist only in handwritten SQL (for example, SQL-only tables, checks, triggers, or objects used only by JDBC).
- The existing files under `src/main/resources/db/manual` are historical/manual scripts. They are **not** replayed by Flyway. Baseline version 24 assumes the existing database already has the schema changes represented by those earlier scripts.
- On a brand-new empty database, V25 is safe and does nothing because the legacy register column is absent; Hibernate then creates JPA-mapped tables. SQL-only objects still need a separately reviewed migration path.
- Hibernate `update` does not reliably repair incompatible existing column definitions or extra legacy NOT NULL columns. Use a reviewed Flyway migration for those cases.
- Do not point the local profile at the client's live database. Do not use baseline-on-migrate against an unknown or production schema.

## Production and automated tests

- Production must explicitly set `SPRING_PROFILES_ACTIVE=prod`. `application-prod.properties` keeps Hibernate at `validate` and Flyway disabled; production schema changes remain separately reviewed.
- Automated tests that activate the `test` profile continue using `application-test.properties` and its isolated H2 `create-drop` database.
- The dedicated MySQL test profile remains isolated and does not use Flyway.
- Never commit real database passwords, JWT secrets, payment credentials or customer data.
