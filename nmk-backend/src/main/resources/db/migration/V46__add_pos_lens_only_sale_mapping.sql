-- Persist whether each POS optical line is a frame-and-lens, lens-only, or frame-only sale.
-- Lens details are stored separately from the prescription for reliable billing and history mapping.
ALTER TABLE pos_sale_items
    ADD COLUMN sale_type VARCHAR(30) NOT NULL DEFAULT 'FRAME_AND_LENS',
    ADD COLUMN lens_details_json TEXT NULL;

UPDATE pos_sale_items
SET sale_type = 'FRAME_ONLY'
WHERE LOWER(COALESCE(prescription_type, '')) = 'frame only';

UPDATE pos_sale_items
SET sale_type = 'CONTACT_LENS'
WHERE LOWER(COALESCE(lens_type, '')) = 'contact'
   OR LOWER(COALESCE(prescription_type, '')) = 'contact lens';
