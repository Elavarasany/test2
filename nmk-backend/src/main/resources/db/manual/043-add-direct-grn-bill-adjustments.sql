-- Preserve supplier invoice adjustments on a direct goods receipt draft.
-- These values are copied to the generated supplier bill when the receipt is confirmed.
ALTER TABLE direct_goods_receipts
    ADD COLUMN cgst DECIMAL(14,2) NOT NULL DEFAULT 0.00,
    ADD COLUMN sgst DECIMAL(14,2) NOT NULL DEFAULT 0.00,
    ADD COLUMN igst DECIMAL(14,2) NOT NULL DEFAULT 0.00,
    ADD COLUMN discount DECIMAL(14,2) NOT NULL DEFAULT 0.00,
    ADD COLUMN charges DECIMAL(14,2) NOT NULL DEFAULT 0.00;
