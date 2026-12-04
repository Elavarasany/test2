-- Reconcile direct GRN quantity constraints on databases that used the partial-schema
-- repair path and therefore created the original 026 table without applying 028.
-- Safe to run after 028 as well. Requires direct_goods_receipt_items to exist.

SET @has_expected_quantity = (
    SELECT COUNT(*) FROM information_schema.columns
    WHERE table_schema = DATABASE()
      AND table_name = 'direct_goods_receipt_items'
      AND column_name = 'expected_quantity'
);
SET @ddl = IF(
    @has_expected_quantity = 0,
    'ALTER TABLE direct_goods_receipt_items ADD COLUMN expected_quantity INT NOT NULL DEFAULT 0 AFTER variant_id',
    'SELECT 1'
);
PREPARE grn_stmt FROM @ddl;
EXECUTE grn_stmt;
DEALLOCATE PREPARE grn_stmt;

-- Preserve the original expected quantity for old rows where it was not stored.
UPDATE direct_goods_receipt_items
SET expected_quantity = received_quantity + missing_quantity
WHERE expected_quantity = 0;

SET @has_quantity_check = (
    SELECT COUNT(*) FROM information_schema.table_constraints
    WHERE constraint_schema = DATABASE()
      AND table_name = 'direct_goods_receipt_items'
      AND constraint_name = 'chk_direct_grn_quantities'
      AND constraint_type = 'CHECK'
);
SET @ddl = IF(
    @has_quantity_check > 0,
    'ALTER TABLE direct_goods_receipt_items DROP CHECK chk_direct_grn_quantities',
    'SELECT 1'
);
PREPARE grn_stmt FROM @ddl;
EXECUTE grn_stmt;
DEALLOCATE PREPARE grn_stmt;

ALTER TABLE direct_goods_receipt_items
    ADD CONSTRAINT chk_direct_grn_quantities CHECK (
        expected_quantity > 0
        AND received_quantity >= 0
        AND received_quantity <= expected_quantity
        AND accepted_quantity >= 0
        AND damaged_quantity >= 0
        AND missing_quantity >= 0
        AND received_quantity = accepted_quantity + damaged_quantity
        AND missing_quantity = expected_quantity - received_quantity
    );
