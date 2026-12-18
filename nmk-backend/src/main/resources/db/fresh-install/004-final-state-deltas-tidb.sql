-- NMK Opticals fresh-install final-state deltas for TiDB Cloud Starter 8.5.x.
-- Apply after 001, 002 and 003, on a brand-new empty TiDB Cloud Starter database (MySQL compatibility mode).
-- Synthesizes the final schema; do not run on an existing database.
-- Legacy UPDATE/backfill statements are intentionally excluded.

-- Direct-procurement idempotency fingerprints (manual 034).
ALTER TABLE direct_goods_receipts
    ADD COLUMN request_fingerprint CHAR(64) NOT NULL;

ALTER TABLE direct_supplier_returns
    ADD COLUMN request_fingerprint CHAR(64) NOT NULL;

-- Supplier invoice adjustments on direct GRN drafts (manual 043).
ALTER TABLE direct_goods_receipts
    ADD COLUMN cgst DECIMAL(14,2) NOT NULL DEFAULT 0.00,
    ADD COLUMN sgst DECIMAL(14,2) NOT NULL DEFAULT 0.00,
    ADD COLUMN igst DECIMAL(14,2) NOT NULL DEFAULT 0.00,
    ADD COLUMN discount DECIMAL(14,2) NOT NULL DEFAULT 0.00,
    ADD COLUMN charges DECIMAL(14,2) NOT NULL DEFAULT 0.00;

-- TiDB requires CHECK constraints to be added after their referenced columns exist.
ALTER TABLE direct_goods_receipts ADD CONSTRAINT chk_direct_grn_cgst_nonnegative CHECK (cgst >= 0);
ALTER TABLE direct_goods_receipts ADD CONSTRAINT chk_direct_grn_sgst_nonnegative CHECK (sgst >= 0);
ALTER TABLE direct_goods_receipts ADD CONSTRAINT chk_direct_grn_igst_nonnegative CHECK (igst >= 0);
ALTER TABLE direct_goods_receipts ADD CONSTRAINT chk_direct_grn_discount_nonnegative CHECK (discount >= 0);
ALTER TABLE direct_goods_receipts ADD CONSTRAINT chk_direct_grn_charges_nonnegative CHECK (charges >= 0);

-- Persistent customer ID format guard (V38).
ALTER TABLE customer_identity_registry
    ADD CONSTRAINT chk_customer_identity_id_format
        CHECK (customer_id REGEXP '^NMK-[0-9]{4}$');

-- Final appointment WhatsApp template and eye-test visitor fields (V44/V50).
ALTER TABLE appointment_whatsapp_outbox
    ADD COLUMN parameter_4 VARCHAR(100) NOT NULL DEFAULT '';

ALTER TABLE pos_eye_test_appointments
    ADD COLUMN gender VARCHAR(30) NULL,
    ADD COLUMN profession VARCHAR(100) NULL,
    ADD COLUMN address VARCHAR(1000) NULL;

-- Exact POS invoice image persistence (V35).
ALTER TABLE whatsapp_bill_outbox
    ADD COLUMN invoice_image MEDIUMBLOB NULL,
    ADD COLUMN invoice_image_content_type VARCHAR(40) NULL;

-- Prescription payments: final V52-V54 state, with no legacy backfill.
ALTER TABLE pos_prescription_order_payments
    ADD COLUMN tendered_amount DECIMAL(12,2) NULL,
    ADD COLUMN change_amount DECIMAL(12,2) NOT NULL DEFAULT 0.00;

ALTER TABLE pos_prescription_order_payments
    DROP CONSTRAINT chk_pos_prescription_payment_type;

ALTER TABLE pos_prescription_order_payments
    ADD CONSTRAINT chk_pos_prescription_payment_type
        CHECK (payment_type IN ('ADVANCE', 'DELIVERY', 'REFUND'));

-- TiDB needs the columns committed before creating an index that references them.
ALTER TABLE pos_prescription_orders
    ADD COLUMN idempotency_key VARCHAR(150) NOT NULL;

ALTER TABLE pos_prescription_orders
    ADD COLUMN request_fingerprint CHAR(64) NOT NULL;

ALTER TABLE pos_prescription_orders
    ADD UNIQUE KEY uk_pos_prescription_order_idempotency (idempotency_key);

ALTER TABLE pos_prescription_orders
    DROP CONSTRAINT chk_pos_prescription_order_amounts;

ALTER TABLE pos_prescription_orders
    ADD CONSTRAINT chk_pos_prescription_order_amounts CHECK (
        subtotal >= 0
        AND discount_amount >= 0
        AND grand_total >= 0
        AND advance_total >= 0
        AND balance_due >= 0
        AND (
            (status = 'DELIVERED' AND balance_due = 0 AND advance_total <= grand_total)
            OR advance_total + balance_due = grand_total
        )
    );

-- Enforce one open shift per register using the canonical status (manual 036).
ALTER TABLE pos_shifts
    ADD COLUMN open_register_id BIGINT
        GENERATED ALWAYS AS (CASE WHEN status = 'OPEN' THEN register_id ELSE NULL END) STORED,
    ADD UNIQUE KEY uk_pos_shifts_one_open_per_register (open_register_id);

-- Wallet-aware POS total integrity (V34/manual 037 final rule).
ALTER TABLE pos_sales
    ADD CONSTRAINT chk_pos_sales_amounts CHECK (
        subtotal >= 0
        AND discount_amount >= 0
        AND discount_amount <= subtotal
        AND wallet_amount_redeemed >= 0
        AND wallet_amount_redeemed <= subtotal - discount_amount
        AND grand_total >= 0
        AND grand_total = subtotal - discount_amount - wallet_amount_redeemed
    );

-- Weighted-average inventory costing integrity (manual 046).
ALTER TABLE inventory_balances
    ADD CONSTRAINT chk_inventory_balance_average_cost
        CHECK (average_unit_cost IS NULL OR average_unit_cost >= 0);

ALTER TABLE inventory_balances
    ADD CONSTRAINT chk_inventory_balance_cost_initialized
        CHECK (cost_initialized = 0 OR average_unit_cost IS NOT NULL);

ALTER TABLE stock_movements
    ADD CONSTRAINT chk_stock_movement_unit_cost
        CHECK (unit_cost IS NULL OR unit_cost >= 0);

ALTER TABLE pos_sale_items
    ADD CONSTRAINT chk_pos_sale_item_cost_snapshot
        CHECK (unit_cost_snapshot IS NULL OR unit_cost_snapshot >= 0);

ALTER TABLE pos_return_items
    ADD CONSTRAINT chk_pos_return_item_cost_snapshot
        CHECK (unit_cost_snapshot IS NULL OR unit_cost_snapshot >= 0);

ALTER TABLE order_items
    ADD CONSTRAINT chk_order_item_cost_snapshot
        CHECK (unit_cost_snapshot IS NULL OR unit_cost_snapshot >= 0);

-- Supplier accounts-payable integrity (manual 022/029).
ALTER TABLE supplier_bills ADD CONSTRAINT chk_supplier_bill_amount CHECK (amount > 0);
ALTER TABLE supplier_bills ADD CONSTRAINT chk_supplier_bill_type CHECK (bill_type IN ('GOODS', 'LANDED_COST', 'OTHER'));
ALTER TABLE supplier_bills ADD CONSTRAINT chk_supplier_bill_status CHECK (status IN ('POSTED', 'VOID'));

ALTER TABLE supplier_payments
    ADD CONSTRAINT fk_supplier_payment_shift FOREIGN KEY (shift_id) REFERENCES pos_shifts(id);

ALTER TABLE supplier_payments ADD CONSTRAINT chk_supplier_payment_amount CHECK (amount > 0);
ALTER TABLE supplier_payments
    ADD CONSTRAINT chk_supplier_payment_method
        CHECK (payment_method IN ('CASH', 'BANK', 'UPI', 'CHEQUE', 'OTHER'));
ALTER TABLE supplier_payments ADD CONSTRAINT chk_supplier_payment_status CHECK (status = 'CONFIRMED');

ALTER TABLE supplier_bill_landed_cost_allocations ADD CONSTRAINT chk_landed_cost_base CHECK (base_goods_value > 0);
ALTER TABLE supplier_bill_landed_cost_allocations ADD CONSTRAINT chk_landed_cost_amount CHECK (allocated_amount >= 0);

ALTER TABLE supplier_bill_credit_notes ADD CONSTRAINT chk_supplier_credit_note_amount CHECK (amount > 0);
ALTER TABLE supplier_bill_credit_notes ADD CONSTRAINT chk_supplier_credit_note_status CHECK (status = 'CONFIRMED');

-- Final POS return vocabulary includes exchanges (manual 033).
ALTER TABLE pos_returns
    ADD CONSTRAINT chk_pos_returns_type CHECK (return_type IN ('RETURN', 'VOID', 'EXCHANGE'));

-- Exactly one ordinary or direct GRN source per landed-cost allocation (manual 035).
-- The direct_goods_receipt_item_id column is already present in the JPA export.
ALTER TABLE supplier_bill_landed_cost_allocations
    MODIFY COLUMN goods_receipt_item_id BIGINT NULL,
    ADD UNIQUE KEY uk_supplier_bill_direct_grn_item (supplier_bill_id, direct_goods_receipt_item_id),
    ADD CONSTRAINT fk_landed_cost_direct_grn_item
        FOREIGN KEY (direct_goods_receipt_item_id) REFERENCES direct_goods_receipt_items(id);

ALTER TABLE supplier_bill_landed_cost_allocations
    ADD CONSTRAINT chk_landed_cost_single_receipt_source CHECK (
        (goods_receipt_item_id IS NOT NULL AND direct_goods_receipt_item_id IS NULL)
        OR
        (goods_receipt_item_id IS NULL AND direct_goods_receipt_item_id IS NOT NULL)
    );

-- Supplier bill final tax defaults, indexes and location/direct-GRN foreign keys.
ALTER TABLE supplier_bills
    MODIFY COLUMN cgst DECIMAL(14,2) NOT NULL DEFAULT 0.00,
    MODIFY COLUMN sgst DECIMAL(14,2) NOT NULL DEFAULT 0.00,
    MODIFY COLUMN igst DECIMAL(14,2) NOT NULL DEFAULT 0.00,
    MODIFY COLUMN discount DECIMAL(14,2) NOT NULL DEFAULT 0.00,
    MODIFY COLUMN charges DECIMAL(14,2) NOT NULL DEFAULT 0.00,
    ADD KEY idx_supplier_bills_location (location_id),
    ADD KEY idx_supplier_bills_direct_grn_source (direct_goods_receipt_id),
    ADD CONSTRAINT fk_supplier_bill_location FOREIGN KEY (location_id) REFERENCES inventory_locations(id),
    ADD CONSTRAINT fk_supplier_bill_direct_grn FOREIGN KEY (direct_goods_receipt_id) REFERENCES direct_goods_receipts(id);

-- Link supplier credit notes to direct supplier returns (manual 031).
ALTER TABLE supplier_bill_credit_notes
    ADD KEY idx_supplier_credit_notes_direct_return (direct_supplier_return_id),
    ADD CONSTRAINT fk_supplier_credit_note_direct_return
        FOREIGN KEY (direct_supplier_return_id) REFERENCES direct_supplier_returns(id);

-- V39 widened the shipment tracking URL to accommodate long courier links.
ALTER TABLE customer_orders
    MODIFY COLUMN tracking_number VARCHAR(2048) NULL;

-- Restore online order outbox relationship absent from the JPA-only export (V39).
ALTER TABLE online_order_whatsapp_outbox
    ADD CONSTRAINT fk_online_order_whatsapp_order FOREIGN KEY (order_id) REFERENCES customer_orders(id);

-- Provider webhook worker due-work index.
ALTER TABLE razorpay_webhook_events
    ADD KEY idx_razorpay_webhook_due (status, next_attempt_at, received_at);

-- Seed only the audit-chain sentinel. No audit events are created.
INSERT INTO admin_audit_chain_state (id, last_event_id, last_hash)
VALUES (1, NULL, REPEAT('0', 64));

-- TiDB does not support triggers. Enforce audit-event append-only access
-- with the restricted application database account described in README.md.
