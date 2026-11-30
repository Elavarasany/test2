-- PO-independent supplier receiving. Legacy PO records remain available for audit history.
CREATE TABLE IF NOT EXISTS direct_goods_receipts (
 id BIGINT NOT NULL AUTO_INCREMENT, receipt_number VARCHAR(40) NOT NULL, supplier_id BIGINT NOT NULL,
 location_id BIGINT NOT NULL, status VARCHAR(20) NOT NULL DEFAULT 'DRAFT', reason VARCHAR(500) NOT NULL,
 idempotency_key VARCHAR(100) NOT NULL, created_by_username VARCHAR(100) NOT NULL,
 confirmed_by_username VARCHAR(100) NULL, created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
 confirmed_at TIMESTAMP NULL, PRIMARY KEY(id), UNIQUE KEY uk_direct_grn_number(receipt_number),
 UNIQUE KEY uk_direct_grn_idempotency(idempotency_key), KEY idx_direct_grn_location_created(location_id,created_at),
 CONSTRAINT fk_direct_grn_supplier FOREIGN KEY(supplier_id) REFERENCES suppliers(id),
 CONSTRAINT fk_direct_grn_location FOREIGN KEY(location_id) REFERENCES inventory_locations(id),
 CONSTRAINT chk_direct_grn_status CHECK(status IN ('DRAFT','CONFIRMED','CANCELLED'))
) ENGINE=InnoDB;
CREATE TABLE IF NOT EXISTS direct_goods_receipt_items (
 id BIGINT NOT NULL AUTO_INCREMENT, receipt_id BIGINT NOT NULL, variant_id BIGINT NOT NULL,
 received_quantity INT NOT NULL, accepted_quantity INT NOT NULL, damaged_quantity INT NOT NULL DEFAULT 0,
 missing_quantity INT NOT NULL DEFAULT 0, unit_cost DECIMAL(12,2) NOT NULL DEFAULT 0,
 batch_number VARCHAR(100) NULL, serial_number VARCHAR(150) NULL, PRIMARY KEY(id),
 KEY idx_direct_grn_item_receipt(receipt_id), KEY idx_direct_grn_item_variant(variant_id),
 CONSTRAINT fk_direct_grn_item_header FOREIGN KEY(receipt_id) REFERENCES direct_goods_receipts(id),
 CONSTRAINT fk_direct_grn_item_variant FOREIGN KEY(variant_id) REFERENCES product_variants(id),
 CONSTRAINT chk_direct_grn_quantities CHECK(received_quantity>0 AND accepted_quantity>=0 AND damaged_quantity>=0 AND missing_quantity>=0 AND received_quantity=accepted_quantity+damaged_quantity+missing_quantity),
 CONSTRAINT chk_direct_grn_cost CHECK(unit_cost>=0)
) ENGINE=InnoDB;