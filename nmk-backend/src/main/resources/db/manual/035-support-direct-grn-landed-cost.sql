-- Extend supplier landed-cost allocations to direct GRN item rows.
-- Existing legacy allocations continue to use goods_receipt_item_id.
ALTER TABLE supplier_bill_landed_cost_allocations
    MODIFY COLUMN goods_receipt_item_id BIGINT NULL,
    ADD COLUMN direct_goods_receipt_item_id BIGINT NULL AFTER goods_receipt_item_id,
    ADD CONSTRAINT uk_supplier_bill_direct_grn_item
        UNIQUE (supplier_bill_id, direct_goods_receipt_item_id),
    ADD CONSTRAINT fk_landed_cost_direct_grn_item
        FOREIGN KEY (direct_goods_receipt_item_id) REFERENCES direct_goods_receipt_items(id),
    ADD CONSTRAINT chk_landed_cost_single_receipt_source
        CHECK (
            (goods_receipt_item_id IS NOT NULL AND direct_goods_receipt_item_id IS NULL)
            OR
            (goods_receipt_item_id IS NULL AND direct_goods_receipt_item_id IS NOT NULL)
        );
