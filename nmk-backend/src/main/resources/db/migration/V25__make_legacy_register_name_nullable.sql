-- Local/staging compatibility migration for legacy POS schemas.
--
-- The canonical JPA mapping and migration 007 use pos_registers.name.
-- Some older manual-test databases also contain register_name NOT NULL.
-- Hibernate does not relax that unmapped legacy column, so inserts fail.
--
-- Preserve the legacy column and its values; only make it nullable.
-- No-op when the legacy column is absent.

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
