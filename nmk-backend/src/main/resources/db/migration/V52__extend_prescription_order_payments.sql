ALTER TABLE pos_prescription_order_payments
    ADD COLUMN tendered_amount DECIMAL(12,2) NULL AFTER amount,
    ADD COLUMN change_amount DECIMAL(12,2) NOT NULL DEFAULT 0.00 AFTER tendered_amount;

ALTER TABLE pos_prescription_order_payments
    DROP CHECK chk_pos_prescription_payment_type;

ALTER TABLE pos_prescription_order_payments
    ADD CONSTRAINT chk_pos_prescription_payment_type
    CHECK (payment_type IN ('ADVANCE', 'DELIVERY', 'REFUND'));
