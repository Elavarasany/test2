-- Compatibility migration for legacy POS shift schemas.
--
-- The current PosShift JPA mapping does not use staff_id. Older databases
-- still have staff_id NOT NULL with a foreign key to staff_accounts, which
-- blocks inserts from the current service because it does not supply a value.
--
-- Preserve the legacy column, its values, and its foreign key. Only make the
-- column nullable. This is a no-op when the legacy column is absent.

SET @legacy_staff_id_definition = (
    SELECT CONCAT(COLUMN_TYPE, ' NULL')
    FROM INFORMATION_SCHEMA.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'pos_shifts'
      AND COLUMN_NAME = 'staff_id'
    LIMIT 1
);

SET @staff_id_compatibility_sql = IF(
    @legacy_staff_id_definition IS NULL,
    'SELECT ''No legacy pos_shifts.staff_id column found; no change required'' AS migration_status',
    CONCAT(
        'ALTER TABLE `pos_shifts` MODIFY COLUMN `staff_id` ',
        @legacy_staff_id_definition
    )
);

PREPARE staff_id_compatibility_stmt FROM @staff_id_compatibility_sql;
EXECUTE staff_id_compatibility_stmt;
DEALLOCATE PREPARE staff_id_compatibility_stmt;
