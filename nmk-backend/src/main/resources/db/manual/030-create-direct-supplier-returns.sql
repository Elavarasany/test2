-- Supplier returns are tied to confirmed direct GRNs, never to a purchase order.
CREATE TABLE IF NOT EXISTS direct_supplier_returns (
    id BIGINT NOT NULL AUTO_INCREMENT,
    return_number VARCHAR(40) NOT NULL,
    direct_goods_receipt_id BIGINT NOT NULL,
    supplier_id BIGINT NOT NULL,
    location_id BIGINT NOT NULL,
    reason VARCHAR(500) NOT NULL,
    idempotency_key VARCHAR(100) NOT NULL,
    created_by_username VARCHAR(100) NOT NULL,
    status VARCHAR(20) NOT NULL DEFAULT 'CONFIRMED',
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uk_direct_supplier_return_number (return_number),
    UNIQUE KEY uk_direct_supplier_return_idempotency (idempotency_key),
    KEY idx_direct_supplier_returns_location (location_id, created_at),
    CONSTRAINT fk_direct_supplier_return_grn FOREIGN KEY (direct_goods_receipt_id) REFERENCES direct_goods_receipts(id),
    CONSTRAINT fk_direct_supplier_return_supplier FOREIGN KEY (supplier_id) REFERENCES suppliers(id),
    CONSTRAINT fk_direct_supplier_return_location FOREIGN KEY (location_id) REFERENCES inventory_locations(id),
    CONSTRAINT chk_direct_supplier_return_status CHECK (status IN ('CONFIRMED'))
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS direct_supplier_return_items (
    id BIGINT NOT NULL AUTO_INCREMENT,
    return_id BIGINT NOT NULL,
    variant_id BIGINT NOT NULL,
    quantity INT NOT NULL,
    unit_cost DECIMAL(12,2) NOT NULL DEFAULT 0.00,
    PRIMARY KEY (id),
    UNIQUE KEY uk_direct_supplier_return_variant (return_id, variant_id),
    KEY idx_direct_supplier_return_items_variant (variant_id),
    CONSTRAINT fk_direct_supplier_return_item_header FOREIGN KEY (return_id) REFERENCES direct_supplier_returns(id),
    CONSTRAINT fk_direct_supplier_return_item_variant FOREIGN KEY (variant_id) REFERENCES product_variants(id),
    CONSTRAINT chk_direct_supplier_return_quantity CHECK (quantity > 0),
    CONSTRAINT chk_direct_supplier_return_cost CHECK (unit_cost >= 0)
) ENGINE=InnoDB;
