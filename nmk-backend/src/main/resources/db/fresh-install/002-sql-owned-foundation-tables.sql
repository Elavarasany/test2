-- NMK Opticals fresh-install SQL-owned foundation tables.
-- These are final table definitions where the reviewed repair script supplies them.
-- Later files apply final ALTER deltas to JPA-owned tables and add remaining
-- feature tables. This file intentionally inserts no business data.
SET FOREIGN_KEY_CHECKS=0;

-- Source: nmk-backend/src/main/resources/db/manual/018-create-api-rate-limit-buckets.sql
CREATE TABLE IF NOT EXISTS api_rate_limit_buckets (
    bucket_key CHAR(64) NOT NULL,
    window_start DATETIME(6) NOT NULL,
    request_count INT NOT NULL,
    expires_at DATETIME(6) NOT NULL,
    PRIMARY KEY (bucket_key),
    KEY idx_api_rate_limit_expiry (expires_at),
    CONSTRAINT chk_api_rate_limit_count CHECK (request_count > 0)
) ENGINE=InnoDB;

-- Source: nmk-backend/src/main/resources/db/manual/032-repair-partial-direct-procurement-schema.sql
CREATE TABLE IF NOT EXISTS direct_goods_receipts (
    id BIGINT NOT NULL AUTO_INCREMENT,
    receipt_number VARCHAR(40) NOT NULL,
    supplier_id BIGINT NOT NULL,
    location_id BIGINT NOT NULL,
    status VARCHAR(20) NOT NULL DEFAULT 'DRAFT',
    reason VARCHAR(500) NOT NULL,
    idempotency_key VARCHAR(100) NOT NULL,
    created_by_username VARCHAR(100) NOT NULL,
    confirmed_by_username VARCHAR(100) NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    confirmed_at TIMESTAMP NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_direct_grn_number (receipt_number),
    UNIQUE KEY uk_direct_grn_idempotency (idempotency_key),
    KEY idx_direct_grn_location_created (location_id, created_at),
    CONSTRAINT fk_direct_grn_supplier FOREIGN KEY (supplier_id) REFERENCES suppliers(id),
    CONSTRAINT fk_direct_grn_location FOREIGN KEY (location_id) REFERENCES inventory_locations(id),
    CONSTRAINT chk_direct_grn_status CHECK (status IN ('DRAFT', 'CONFIRMED', 'CANCELLED'))
) ENGINE=InnoDB;

-- Source: nmk-backend/src/main/resources/db/manual/032-repair-partial-direct-procurement-schema.sql
CREATE TABLE IF NOT EXISTS direct_goods_receipt_items (
    id BIGINT NOT NULL AUTO_INCREMENT,
    receipt_id BIGINT NOT NULL,
    variant_id BIGINT NOT NULL,
    expected_quantity INT NOT NULL,
    received_quantity INT NOT NULL,
    accepted_quantity INT NOT NULL,
    damaged_quantity INT NOT NULL DEFAULT 0,
    missing_quantity INT NOT NULL DEFAULT 0,
    unit_cost DECIMAL(12,2) NOT NULL DEFAULT 0,
    batch_number VARCHAR(100) NULL,
    serial_number VARCHAR(150) NULL,
    PRIMARY KEY (id),
    KEY idx_direct_grn_item_receipt (receipt_id),
    KEY idx_direct_grn_item_variant (variant_id),
    CONSTRAINT fk_direct_grn_item_header FOREIGN KEY (receipt_id) REFERENCES direct_goods_receipts(id),
    CONSTRAINT fk_direct_grn_item_variant FOREIGN KEY (variant_id) REFERENCES product_variants(id),
    CONSTRAINT chk_direct_grn_quantities CHECK (
        expected_quantity > 0
        AND received_quantity >= 0
        AND received_quantity <= expected_quantity
        AND accepted_quantity >= 0
        AND damaged_quantity >= 0
        AND missing_quantity >= 0
        AND received_quantity = accepted_quantity + damaged_quantity
        AND missing_quantity = expected_quantity - received_quantity
    ),
    CONSTRAINT chk_direct_grn_cost CHECK (unit_cost >= 0)
) ENGINE=InnoDB;

-- Source: nmk-backend/src/main/resources/db/manual/032-repair-partial-direct-procurement-schema.sql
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

-- Source: nmk-backend/src/main/resources/db/manual/032-repair-partial-direct-procurement-schema.sql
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

-- Source: nmk-backend/src/main/resources/db/manual/041-create-direct-grn-supplier-bill-items.sql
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

-- Source: nmk-backend/src/main/resources/db/manual/045-create-pos-invoice-sequences.sql
CREATE TABLE pos_invoice_sequences (
    financial_year VARCHAR(9) NOT NULL,
    last_number BIGINT NOT NULL DEFAULT 0,
    updated_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    PRIMARY KEY (financial_year),
    CONSTRAINT chk_pos_invoice_sequence_nonnegative CHECK (last_number >= 0)
) ENGINE=InnoDB;

SET FOREIGN_KEY_CHECKS=1;
