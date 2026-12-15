CREATE TABLE pos_prescription_orders (
    id BIGINT NOT NULL AUTO_INCREMENT,
    order_number VARCHAR(40) NOT NULL,
    location_id BIGINT NOT NULL,
    customer_id BIGINT NULL,
    customer_name VARCHAR(150) NOT NULL,
    customer_phone VARCHAR(10) NOT NULL,
    status VARCHAR(20) NOT NULL DEFAULT 'PENDING',
    expected_delivery_date DATE NULL,
    item_snapshot_json LONGTEXT NOT NULL,
    prescription_snapshot_json TEXT NULL,
    subtotal DECIMAL(12,2) NOT NULL,
    discount_amount DECIMAL(12,2) NOT NULL DEFAULT 0.00,
    grand_total DECIMAL(12,2) NOT NULL,
    advance_total DECIMAL(12,2) NOT NULL DEFAULT 0.00,
    balance_due DECIMAL(12,2) NOT NULL,
    sale_id BIGINT NULL,
    created_by VARCHAR(100) NOT NULL,
    delivered_by VARCHAR(100) NULL,
    cancelled_by VARCHAR(100) NULL,
    cancellation_reason VARCHAR(500) NULL,
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    delivered_at DATETIME NULL,
    cancelled_at DATETIME NULL,
    version BIGINT NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    UNIQUE KEY uk_pos_prescription_order_number (order_number),
    UNIQUE KEY uk_pos_prescription_order_sale (sale_id),
    KEY idx_pos_prescription_order_location_status (location_id, status, created_at, id),
    KEY idx_pos_prescription_order_phone (customer_phone, created_at, id),
    CONSTRAINT fk_pos_prescription_order_location FOREIGN KEY (location_id)
        REFERENCES inventory_locations(id),
    CONSTRAINT fk_pos_prescription_order_sale FOREIGN KEY (sale_id)
        REFERENCES pos_sales(id),
    CONSTRAINT chk_pos_prescription_order_status
        CHECK (status IN ('PENDING', 'READY_FOR_DELIVERY', 'DELIVERED', 'CANCELLED')),
    CONSTRAINT chk_pos_prescription_order_amounts
        CHECK (subtotal >= 0 AND discount_amount >= 0 AND grand_total >= 0
            AND advance_total >= 0 AND balance_due >= 0
            AND advance_total + balance_due = grand_total)
);

CREATE TABLE pos_prescription_order_payments (
    id BIGINT NOT NULL AUTO_INCREMENT,
    order_id BIGINT NOT NULL,
    payment_type VARCHAR(12) NOT NULL,
    payment_method VARCHAR(20) NOT NULL,
    amount DECIMAL(12,2) NOT NULL,
    transaction_reference VARCHAR(150) NULL,
    idempotency_key VARCHAR(150) NOT NULL,
    shift_id BIGINT NULL,
    created_by VARCHAR(100) NOT NULL,
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uk_pos_prescription_payment_idempotency (idempotency_key),
    KEY idx_pos_prescription_payment_order (order_id, created_at, id),
    CONSTRAINT fk_pos_prescription_payment_order FOREIGN KEY (order_id)
        REFERENCES pos_prescription_orders(id),
    CONSTRAINT chk_pos_prescription_payment_type CHECK (payment_type IN ('ADVANCE', 'REFUND')),
    CONSTRAINT chk_pos_prescription_payment_method CHECK (payment_method IN ('CASH', 'UPI', 'CARD')),
    CONSTRAINT chk_pos_prescription_payment_amount CHECK (amount > 0)
);

CREATE TABLE pos_prescription_order_status_history (
    id BIGINT NOT NULL AUTO_INCREMENT,
    order_id BIGINT NOT NULL,
    from_status VARCHAR(20) NULL,
    to_status VARCHAR(20) NOT NULL,
    note VARCHAR(500) NULL,
    changed_by VARCHAR(100) NOT NULL,
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    KEY idx_pos_prescription_status_order (order_id, created_at, id),
    CONSTRAINT fk_pos_prescription_status_order FOREIGN KEY (order_id)
        REFERENCES pos_prescription_orders(id),
    CONSTRAINT chk_pos_prescription_status_to
        CHECK (to_status IN ('PENDING', 'READY_FOR_DELIVERY', 'DELIVERED', 'CANCELLED'))
);
