-- Missing quantity is the shortfall against expected quantity, not part of delivered quantity.
ALTER TABLE direct_goods_receipt_items
    ADD COLUMN expected_quantity INT NOT NULL DEFAULT 0 AFTER variant_id;

UPDATE direct_goods_receipt_items
SET expected_quantity = received_quantity + missing_quantity
WHERE expected_quantity = 0;

ALTER TABLE direct_goods_receipt_items
    DROP CHECK chk_direct_grn_quantities,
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
