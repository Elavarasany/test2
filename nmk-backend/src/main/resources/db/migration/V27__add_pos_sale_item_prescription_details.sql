-- Preserve optical prescription details with each POS sale line.
-- Existing sales remain valid with nullable prescription fields.

ALTER TABLE pos_sale_items
    ADD COLUMN prescription_type VARCHAR(50) NULL,
    ADD COLUMN lens_type VARCHAR(100) NULL,
    ADD COLUMN photochromic BOOLEAN NULL,
    ADD COLUMN prescription_json TEXT NULL;
