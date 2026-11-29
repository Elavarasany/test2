-- NMK Opticals — compatibility migration 025.
--
-- Purpose:
-- Some earlier/local POS database schemas contain an extra legacy
-- pos_registers.register_name column alongside the canonical "name" column.
-- The current PosRegister entity and migration 007 use "name". Hibernate
-- therefore omits register_name on INSERT, which fails when that legacy
-- column is NOT NULL and has no default.
--
-- This migration preserves the legacy column and its existing values, but
-- makes it nullable so current application inserts can use the canonical
-- "name" column. It is a no-op when the legacy column is absent.
--
-- Review and back up the target database before running. Test on a staging
-- or disposable database first. Do not run against a live client database
-- without explicit approval.

SET @legacy_register_name_definition = (
    SELECT CONCAT(
        COLUMN_TYPE,
        CASE
            WHEN CHARACTER_SET_NAME IS NOT NULL
                THEN CONCAT(' CHARACTER SET ', CHARACTER_SET_NAME)
            ELSE ''
        END,
        CASE
            WHEN COLLATION_NAME IS NOT NULL
                THEN CONCAT(' COLLATE ', COLLATION_NAME)
            ELSE ''
        END,
        ' NULL'
    )
    FROM INFORMATION_SCHEMA.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'pos_registers'
      AND COLUMN_NAME = 'register_name'
    LIMIT 1
);

SET @register_name_compatibility_sql = IF(
    @legacy_register_name_definition IS NULL,
    'SELECT ''No legacy pos_registers.register_name column found; no change required'' AS migration_status',
    CONCAT(
        'ALTER TABLE `pos_registers` MODIFY COLUMN `register_name` ',
        @legacy_register_name_definition
    )
);

PREPARE register_name_compatibility_stmt FROM @register_name_compatibility_sql;
EXECUTE register_name_compatibility_stmt;
DEALLOCATE PREPARE register_name_compatibility_stmt;
