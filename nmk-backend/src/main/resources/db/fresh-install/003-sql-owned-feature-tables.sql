-- NMK Opticals fresh-install SQL-owned feature tables.
-- Extracted CREATE TABLE statements only from Flyway V32/V33 and V39-V58.
-- Historical UPDATE/backfill statements are deliberately excluded: this is a
-- fresh-data install, not a migration of old sales/orders.
-- V52-V54 final ALTER deltas for prescription payments are still applied in
-- 004-final-state-deltas.sql before this package is production-ready.
SET FOREIGN_KEY_CHECKS=0;

-- Source: nmk-backend/src/main/resources/db/migration/V32__add_customer_wallet.sql
CREATE TABLE customer_wallet_accounts (
    customer_key VARCHAR(10) NOT NULL PRIMARY KEY,
    balance DECIMAL(12,2) NOT NULL DEFAULT 0.00,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    CONSTRAINT chk_customer_wallet_balance CHECK (balance >= 0)
);

-- Source: nmk-backend/src/main/resources/db/migration/V32__add_customer_wallet.sql
CREATE TABLE customer_wallet_transactions (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    customer_key VARCHAR(10) NOT NULL,
    transaction_type VARCHAR(20) NOT NULL,
    amount DECIMAL(12,2) NOT NULL,
    reference_key VARCHAR(150) NOT NULL,
    sale_id BIGINT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uk_customer_wallet_reference UNIQUE (reference_key),
    INDEX idx_customer_wallet_customer_created (customer_key, created_at, id),
    CONSTRAINT fk_customer_wallet_transaction_sale FOREIGN KEY (sale_id) REFERENCES pos_sales(id)
);

-- Source: nmk-backend/src/main/resources/db/migration/V33__add_whatsapp_bill_outbox.sql
CREATE TABLE whatsapp_customer_consents (
    customer_key VARCHAR(10) NOT NULL PRIMARY KEY,
    phone_e164 VARCHAR(15) NOT NULL,
    opted_in BOOLEAN NOT NULL DEFAULT FALSE,
    consent_source VARCHAR(40) NOT NULL,
    consent_at TIMESTAMP NULL,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    INDEX idx_whatsapp_consent_phone (phone_e164)
);

-- Source: nmk-backend/src/main/resources/db/migration/V33__add_whatsapp_bill_outbox.sql
CREATE TABLE whatsapp_bill_outbox (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    sale_id BIGINT NOT NULL,
    recipient_phone VARCHAR(15) NOT NULL,
    status VARCHAR(24) NOT NULL,
    provider_message_id VARCHAR(120) NULL,
    attempts INT NOT NULL DEFAULT 0,
    last_error VARCHAR(1000) NULL,
    next_attempt_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    sent_at TIMESTAMP NULL,
    delivered_at TIMESTAMP NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    CONSTRAINT uk_whatsapp_outbox_sale UNIQUE (sale_id),
    CONSTRAINT uk_whatsapp_provider_message UNIQUE (provider_message_id),
    CONSTRAINT fk_whatsapp_outbox_sale FOREIGN KEY (sale_id) REFERENCES pos_sales(id),
    INDEX idx_whatsapp_outbox_dispatch (status, next_attempt_at, attempts)
);

-- Source: nmk-backend/src/main/resources/db/migration/V39__add_online_order_whatsapp_outbox.sql
CREATE TABLE online_order_whatsapp_outbox (
 id BIGINT NOT NULL AUTO_INCREMENT, order_id BIGINT NOT NULL, event_type VARCHAR(30) NOT NULL,
 event_key VARCHAR(100) NOT NULL, recipient_phone VARCHAR(20) NOT NULL, template_name VARCHAR(100) NOT NULL,
 template_language VARCHAR(20) NOT NULL DEFAULT 'en', parameter_1 VARCHAR(255) NOT NULL,
 parameter_2 VARCHAR(2048) NULL, parameter_3 VARCHAR(100) NULL, status VARCHAR(20) NOT NULL DEFAULT 'PENDING',
 attempts INT NOT NULL DEFAULT 0, next_attempt_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
 provider_message_id VARCHAR(100) NULL, last_error VARCHAR(1000) NULL, sent_at DATETIME NULL, delivered_at DATETIME NULL,
 created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
 updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
 PRIMARY KEY(id), UNIQUE KEY uk_online_order_whatsapp_event(event_key),
 KEY idx_online_order_whatsapp_due(status,next_attempt_at,id),
 CONSTRAINT fk_online_order_whatsapp_order FOREIGN KEY(order_id) REFERENCES customer_orders(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- Source: nmk-backend/src/main/resources/db/migration/V40__add_appointment_whatsapp_outbox.sql
CREATE TABLE appointment_whatsapp_outbox (
    id BIGINT NOT NULL AUTO_INCREMENT,
    appointment_id BIGINT NOT NULL,
    event_key VARCHAR(100) NOT NULL,
    recipient_phone VARCHAR(20) NOT NULL,
    template_name VARCHAR(100) NOT NULL,
    template_language VARCHAR(20) NOT NULL DEFAULT 'en',
    parameter_1 VARCHAR(255) NOT NULL,
    parameter_2 VARCHAR(100) NOT NULL,
    parameter_3 VARCHAR(100) NOT NULL,
    status VARCHAR(20) NOT NULL DEFAULT 'PENDING',
    attempts INT NOT NULL DEFAULT 0,
    next_attempt_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    provider_message_id VARCHAR(100) NULL,
    last_error VARCHAR(1000) NULL,
    sent_at DATETIME NULL,
    delivered_at DATETIME NULL,
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uk_appointment_whatsapp_event (event_key),
    KEY idx_appointment_whatsapp_due (status,next_attempt_at,id),
    KEY idx_appointment_whatsapp_message (provider_message_id),
    CONSTRAINT fk_appointment_whatsapp_appointment
        FOREIGN KEY (appointment_id) REFERENCES appointments(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- Source: nmk-backend/src/main/resources/db/migration/V41__create_appointment_booking_lock.sql
CREATE TABLE IF NOT EXISTS appointment_booking_lock (
    id BIGINT NOT NULL,
    PRIMARY KEY (id)
) ENGINE=InnoDB;

-- Source: nmk-backend/src/main/resources/db/migration/V48__create_admin_notifications_and_push_subscriptions.sql
CREATE TABLE admin_notifications (
    id BIGINT NOT NULL AUTO_INCREMENT,
    admin_username VARCHAR(255) NOT NULL,
    notification_type VARCHAR(30) NOT NULL,
    title VARCHAR(180) NOT NULL,
    body VARCHAR(500) NOT NULL,
    target_path VARCHAR(500) NOT NULL,
    entity_id VARCHAR(100) NOT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    read_at TIMESTAMP NULL,
    PRIMARY KEY (id),
    INDEX idx_admin_notifications_unread (admin_username, read_at, notification_type, created_at),
    INDEX idx_admin_notifications_created (admin_username, created_at)
);

-- Source: nmk-backend/src/main/resources/db/migration/V48__create_admin_notifications_and_push_subscriptions.sql
CREATE TABLE admin_push_subscriptions (
    id BIGINT NOT NULL AUTO_INCREMENT,
    admin_username VARCHAR(255) NOT NULL,
    endpoint TEXT NOT NULL,
    endpoint_hash CHAR(64) NOT NULL,
    p256dh VARCHAR(255) NOT NULL,
    auth VARCHAR(255) NOT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uk_admin_push_endpoint_hash (endpoint_hash),
    INDEX idx_admin_push_admin (admin_username)
);

-- Source: nmk-backend/src/main/resources/db/migration/V49__create_pos_eye_test_appointments.sql
CREATE TABLE pos_eye_test_appointments (
    id BIGINT NOT NULL AUTO_INCREMENT,
    location_id BIGINT NOT NULL,
    customer_name VARCHAR(150) NOT NULL,
    phone_normalized VARCHAR(10) NOT NULL,
    age INT NULL,
    appointment_type VARCHAR(20) NOT NULL,
    appointment_date DATE NOT NULL,
    appointment_time TIME NULL,
    status VARCHAR(20) NOT NULL,
    examiner VARCHAR(150) NULL,
    power_readings TEXT NULL,
    remarks VARCHAR(2000) NULL,
    created_by VARCHAR(100) NOT NULL,
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    KEY idx_pos_eye_test_phone_date (phone_normalized, appointment_date, id),
    KEY idx_pos_eye_test_location_date (location_id, appointment_date, status),
    CONSTRAINT fk_pos_eye_test_location FOREIGN KEY (location_id)
        REFERENCES inventory_locations(id),
    CONSTRAINT chk_pos_eye_test_type CHECK (appointment_type IN ('WALK_IN', 'SCHEDULED')),
    CONSTRAINT chk_pos_eye_test_status CHECK (status IN ('BOOKED', 'CHECKED_IN', 'COMPLETED', 'CANCELLED', 'NO_SHOW'))
);

-- Source: nmk-backend/src/main/resources/db/migration/V51__create_pos_prescription_orders.sql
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

-- Source: nmk-backend/src/main/resources/db/migration/V51__create_pos_prescription_orders.sql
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

-- Source: nmk-backend/src/main/resources/db/migration/V51__create_pos_prescription_orders.sql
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

-- Source: nmk-backend/src/main/resources/db/migration/V55__create_pos_delivery_tracking_and_sale_payment_idempotency.sql
CREATE TABLE pos_delivery_orders (
    id BIGINT NOT NULL AUTO_INCREMENT,
    order_number VARCHAR(40) NOT NULL,
    sale_id BIGINT NOT NULL,
    location_id BIGINT NOT NULL,
    customer_name VARCHAR(150) NULL,
    customer_phone VARCHAR(30) NULL,
    status VARCHAR(20) NOT NULL DEFAULT 'PENDING',
    item_snapshot_json LONGTEXT NOT NULL,
    prescription_snapshot_json LONGTEXT NULL,
    grand_total DECIMAL(12,2) NOT NULL,
    paid_total DECIMAL(12,2) NOT NULL,
    balance_due DECIMAL(12,2) NOT NULL,
    created_by VARCHAR(100) NOT NULL,
    updated_by VARCHAR(100) NULL,
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    completed_at DATETIME NULL,
    version BIGINT NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    UNIQUE KEY uk_pos_delivery_order_number (order_number),
    UNIQUE KEY uk_pos_delivery_order_sale (sale_id),
    KEY idx_pos_delivery_location_status (location_id, status, created_at, id),
    KEY idx_pos_delivery_phone (customer_phone, created_at),
    CONSTRAINT fk_pos_delivery_sale FOREIGN KEY (sale_id) REFERENCES pos_sales(id),
    CONSTRAINT fk_pos_delivery_location FOREIGN KEY (location_id) REFERENCES inventory_locations(id),
    CONSTRAINT chk_pos_delivery_status CHECK (status IN ('PENDING','FOR_DELIVERY','COMPLETED')),
    CONSTRAINT chk_pos_delivery_amounts CHECK (grand_total >= 0 AND paid_total >= 0 AND balance_due >= 0)
);

-- Source: nmk-backend/src/main/resources/db/migration/V55__create_pos_delivery_tracking_and_sale_payment_idempotency.sql
CREATE TABLE pos_sale_payment_idempotency (
    id BIGINT NOT NULL AUTO_INCREMENT,
    sale_id BIGINT NOT NULL,
    idempotency_key VARCHAR(150) NOT NULL,
    payment_id BIGINT NOT NULL,
    amount DECIMAL(12,2) NOT NULL,
    payment_method VARCHAR(20) NOT NULL,
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uk_pos_sale_payment_idempotency (idempotency_key),
    CONSTRAINT fk_pos_sale_payment_idem_sale FOREIGN KEY (sale_id) REFERENCES pos_sales(id),
    CONSTRAINT fk_pos_sale_payment_idem_payment FOREIGN KEY (payment_id) REFERENCES pos_payments(id)
);

-- Source: nmk-backend/src/main/resources/db/migration/V56__backfill_delivered_prescription_sales_into_delivery_tracking.sql
CREATE TABLE pos_delivery_order_status_history (
    id BIGINT NOT NULL AUTO_INCREMENT,
    delivery_order_id BIGINT NOT NULL,
    from_status VARCHAR(20) NULL,
    to_status VARCHAR(20) NOT NULL,
    changed_by VARCHAR(100) NOT NULL,
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    KEY idx_pos_delivery_status_history (delivery_order_id, created_at, id),
    CONSTRAINT fk_pos_delivery_status_history_order FOREIGN KEY (delivery_order_id)
      REFERENCES pos_delivery_orders(id),
    CONSTRAINT chk_pos_delivery_status_history CHECK (to_status IN ('PENDING','FOR_DELIVERY','COMPLETED'))
);

-- Source: nmk-backend/src/main/resources/db/migration/V57__create_pos_wastage_control.sql
CREATE TABLE pos_wastage_entries (
    id BIGINT NOT NULL AUTO_INCREMENT,
    location_id BIGINT NOT NULL,
    product_id BIGINT NOT NULL,
    variant_id BIGINT NOT NULL,
    product_name VARCHAR(255) NOT NULL,
    variant_name VARCHAR(255) NOT NULL,
    sku VARCHAR(100) NOT NULL,
    reason_code VARCHAR(30) NOT NULL,
    reason_detail VARCHAR(500) NULL,
    quantity INT NOT NULL,
    unit_cost_snapshot DECIMAL(14,4) NULL,
    idempotency_key VARCHAR(150) NOT NULL,
    created_by VARCHAR(100) NOT NULL,
    recorded_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    UNIQUE KEY uk_pos_wastage_idempotency (idempotency_key),
    KEY idx_pos_wastage_location_date (location_id, recorded_at, id),
    KEY idx_pos_wastage_reason (location_id, reason_code, recorded_at),
    KEY idx_pos_wastage_variant (location_id, variant_id, recorded_at),
    CONSTRAINT fk_pos_wastage_location FOREIGN KEY (location_id) REFERENCES inventory_locations(id),
    CONSTRAINT fk_pos_wastage_product FOREIGN KEY (product_id) REFERENCES products(id),
    CONSTRAINT fk_pos_wastage_variant FOREIGN KEY (variant_id) REFERENCES product_variants(id),
    CONSTRAINT chk_pos_wastage_reason CHECK (reason_code IN ('DAMAGED','EXPIRED','LOST_MISSING','SUPPLIER_DAMAGED')),
    CONSTRAINT chk_pos_wastage_quantity CHECK (quantity > 0),
    CONSTRAINT chk_pos_wastage_cost CHECK (unit_cost_snapshot IS NULL OR unit_cost_snapshot >= 0)
) ENGINE=InnoDB;

-- Source: nmk-backend/src/main/resources/db/migration/V58__create_pos_operating_expenses.sql
CREATE TABLE pos_operating_expenses (
    id BIGINT NOT NULL AUTO_INCREMENT,
    expense_number VARCHAR(32) NOT NULL,
    location_id BIGINT NOT NULL,
    item_name VARCHAR(180) NOT NULL,
    category VARCHAR(30) NOT NULL,
    payment_mode VARCHAR(30) NOT NULL,
    amount DECIMAL(12,2) NOT NULL,
    expense_date DATE NOT NULL,
    notes VARCHAR(500) NULL,
    created_by VARCHAR(100) NOT NULL,
    idempotency_key VARCHAR(150) NOT NULL,
    recorded_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    UNIQUE KEY uk_pos_operating_expense_number (expense_number),
    UNIQUE KEY uk_pos_operating_expense_idempotency (idempotency_key),
    KEY idx_pos_operating_expense_location_date (location_id, expense_date, id),
    KEY idx_pos_operating_expense_category (location_id, category, expense_date),
    CONSTRAINT fk_pos_operating_expense_location FOREIGN KEY (location_id) REFERENCES inventory_locations(id),
    CONSTRAINT chk_pos_operating_expense_amount CHECK (amount > 0),
    CONSTRAINT chk_pos_operating_expense_category CHECK (category IN ('FIXED_PAYROLL','FIXED_RENT','UTILITIES','OPERATIONS','MAINTENANCE','OTHER')),
    CONSTRAINT chk_pos_operating_expense_payment CHECK (payment_mode IN ('CASH','UPI','CARD','BANK_TRANSFER','CHEQUE'))
) ENGINE=InnoDB;

-- Required singleton rows for appointment booking serialization and customer IDs.
INSERT INTO appointment_booking_lock (id) VALUES (1);
INSERT INTO customer_identity_sequence (id, next_value) VALUES (1, 1);

SET FOREIGN_KEY_CHECKS=1;
