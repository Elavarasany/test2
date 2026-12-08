-- Preserve supplier invoice adjustments on a direct goods receipt draft.
-- Values are copied to supplier_bills when the receipt is confirmed.
ALTER TABLE direct_goods_receipts
    ADD COLUMN cgst DECIMAL(14,2) NOT NULL DEFAULT 0.00,
    ADD COLUMN sgst DECIMAL(14,2) NOT NULL DEFAULT 0.00,
    ADD COLUMN igst DECIMAL(14,2) NOT NULL DEFAULT 0.00,
    ADD COLUMN discount DECIMAL(14,2) NOT NULL DEFAULT 0.00,
    ADD COLUMN charges DECIMAL(14,2) NOT NULL DEFAULT 0.00,
    ADD CONSTRAINT chk_direct_grn_cgst_nonnegative CHECK (cgst >= 0),
    ADD CONSTRAINT chk_direct_grn_sgst_nonnegative CHECK (sgst >= 0),
    ADD CONSTRAINT chk_direct_grn_igst_nonnegative CHECK (igst >= 0),
    ADD CONSTRAINT chk_direct_grn_discount_nonnegative CHECK (discount >= 0),
    ADD CONSTRAINT chk_direct_grn_charges_nonnegative CHECK (charges >= 0);
