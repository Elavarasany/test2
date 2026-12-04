-- NMK Opticals — migration 040: ensure customer website visibility metadata exists.
--
-- Idempotent production-safe equivalent of Flyway V29. The production profile
-- disables Flyway and applies reviewed SQL manually. This script is safe to run
-- whether products.website_visible already exists or not.
--
-- Existing products default to visible to preserve the previous storefront
-- behaviour. Administrators can then hide individual products explicitly.

SET @website_visible_exists = (
    SELECT COUNT(*)
    FROM information_schema.columns
    WHERE table_schema = DATABASE()
      AND table_name = 'products'
      AND column_name = 'website_visible'
);

SET @website_visible_ddl = IF(
    @website_visible_exists = 0,
    'ALTER TABLE products ADD COLUMN website_visible BOOLEAN NOT NULL DEFAULT TRUE',
    'SELECT ''products.website_visible already exists'' AS migration_status'
);

PREPARE website_visible_stmt FROM @website_visible_ddl;
EXECUTE website_visible_stmt;
DEALLOCATE PREPARE website_visible_stmt;

SHOW COLUMNS FROM products LIKE 'website_visible';
