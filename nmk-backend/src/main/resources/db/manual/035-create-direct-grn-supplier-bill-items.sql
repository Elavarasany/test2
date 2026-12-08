-- Link each confirmed direct goods-receipt bill to the accepted product quantities
-- that created the payable. Rejected/damaged/missing quantities are intentionally excluded.
-- Apply after 022, 026, and 027. Take a backup and verify the existing schema first.

CREATE TABLE supplier_bill_items (
    id BIGINT NOT NULL AUTO_INCREMENT,
    supplier_bill_id BIGINT NOT NULL,
    direct_goods_receipt_item_id BIGINT NOT NULL,
    variant_id BIGINT NOT NULL,
    accepted_quantity INT NOT NULL,
    unit_cost DECIMAL(14,2) NOT NULL,
    line_amount DECIMAL(14,2) NOT NULL,
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    CONSTRAINT uk_supplier_bill_item_receipt_line UNIQUE (direct_goods_receipt_item_id),
    CONSTRAINT fk_supplier_bill_item_bill FOREIGN KEY (supplier_bill_id) REFERENCES supplier_bills(id),
    CONSTRAINT fk_supplier_bill_item_receipt_line FOREIGN KEY (direct_goods_receipt_item_id) REFERENCES direct_goods_receipt_items(id),
    CONSTRAINT fk_supplier_bill_item_variant FOREIGN KEY (variant_id) REFERENCES product_variants(id),
    CONSTRAINT chk_supplier_bill_item_quantity CHECK (accepted_quantity > 0),
    CONSTRAINT chk_supplier_bill_item_unit_cost CHECK (unit_cost > 0),
    CONSTRAINT chk_supplier_bill_item_amount CHECK (line_amount > 0),
    INDEX idx_supplier_bill_items_bill (supplier_bill_id),
    INDEX idx_supplier_bill_items_variant (variant_id)
) ENGINE=InnoDB;

-- The direct GRN header is locked during confirmation, making one payable per receipt
-- an application-level invariant. This index supports receipt-to-bill lookup.
CREATE INDEX idx_supplier_bills_direct_grn_source
    ON supplier_bills (direct_goods_receipt_id);
