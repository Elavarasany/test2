-- Add supplier master details and supplier invoice tax/adjustment metadata.
-- Existing supplier and bill records are preserved; all new fields are nullable or defaulted.
ALTER TABLE suppliers
    ADD COLUMN gstin VARCHAR(20) NULL,
    ADD COLUMN payment_terms VARCHAR(120) NULL,
    ADD COLUMN bank_name VARCHAR(120) NULL,
    ADD COLUMN bank_account_name VARCHAR(160) NULL,
    ADD COLUMN bank_account_number VARCHAR(40) NULL,
    ADD COLUMN bank_ifsc VARCHAR(20) NULL,
    ADD COLUMN notes VARCHAR(1000) NULL;

ALTER TABLE supplier_bills
    ADD COLUMN location_id BIGINT NULL,
    ADD COLUMN direct_goods_receipt_id BIGINT NULL,
    ADD COLUMN cgst DECIMAL(14,2) NOT NULL DEFAULT 0.00,
    ADD COLUMN sgst DECIMAL(14,2) NOT NULL DEFAULT 0.00,
    ADD COLUMN igst DECIMAL(14,2) NOT NULL DEFAULT 0.00,
    ADD COLUMN discount DECIMAL(14,2) NOT NULL DEFAULT 0.00,
    ADD COLUMN charges DECIMAL(14,2) NOT NULL DEFAULT 0.00,
    ADD COLUMN attachment_url VARCHAR(1000) NULL,
    ADD KEY idx_supplier_bills_location (location_id),
    ADD KEY idx_supplier_bills_direct_grn (direct_goods_receipt_id),
    ADD CONSTRAINT fk_supplier_bill_location FOREIGN KEY (location_id) REFERENCES inventory_locations(id),
    ADD CONSTRAINT fk_supplier_bill_direct_grn FOREIGN KEY (direct_goods_receipt_id) REFERENCES direct_goods_receipts(id);
