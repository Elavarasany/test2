-- Repair partially applied direct-procurement schema.
-- Use this when legacy supplier/bill columns from migrations 027/031 already exist,
-- but the four direct-procurement tables are missing (or this repair needs rerunning).
-- Requires suppliers, inventory_locations, product_variants and supplier_bill_credit_notes.
-- Run against the intended database. All CREATE/ALTER operations below are rerunnable.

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

-- This table is created with the corrected expected/received quantity model from
-- migration 028, so a fresh repair does not need a follow-up ALTER.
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

-- Migration 031 may already have added this column on an existing database.
SET @ddl = IF(
    EXISTS (
        SELECT 1 FROM information_schema.columns
        WHERE table_schema = DATABASE()
          AND table_name = 'supplier_bill_credit_notes'
          AND column_name = 'direct_supplier_return_id'
    ),
    'SELECT 1',
    'ALTER TABLE supplier_bill_credit_notes ADD COLUMN direct_supplier_return_id BIGINT NULL'
);
PREPARE repair_stmt FROM @ddl;
EXECUTE repair_stmt;
DEALLOCATE PREPARE repair_stmt;

-- Add the index only when it is not already present.
SET @ddl = IF(
    EXISTS (
        SELECT 1 FROM information_schema.statistics
        WHERE table_schema = DATABASE()
          AND table_name = 'supplier_bill_credit_notes'
          AND index_name = 'idx_supplier_credit_notes_direct_return'
    ),
    'SELECT 1',
    'ALTER TABLE supplier_bill_credit_notes ADD KEY idx_supplier_credit_notes_direct_return (direct_supplier_return_id)'
);
PREPARE repair_stmt FROM @ddl;
EXECUTE repair_stmt;
DEALLOCATE PREPARE repair_stmt;

-- Add the FK only when it is not already present.
SET @ddl = IF(
    EXISTS (
        SELECT 1 FROM information_schema.table_constraints
        WHERE constraint_schema = DATABASE()
          AND table_name = 'supplier_bill_credit_notes'
          AND constraint_name = 'fk_supplier_credit_note_direct_return'
          AND constraint_type = 'FOREIGN KEY'
    ),
    'SELECT 1',
    'ALTER TABLE supplier_bill_credit_notes ADD CONSTRAINT fk_supplier_credit_note_direct_return FOREIGN KEY (direct_supplier_return_id) REFERENCES direct_supplier_returns(id)'
);
PREPARE repair_stmt FROM @ddl;
EXECUTE repair_stmt;
DEALLOCATE PREPARE repair_stmt;
