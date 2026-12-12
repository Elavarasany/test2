-- Persist optical sale classification and lens specifications on each POS sale line.
-- Existing records are classified from their product category and prescription metadata.
ALTER TABLE pos_sale_items
    ADD COLUMN sale_type VARCHAR(30) NOT NULL DEFAULT 'STANDARD',
    ADD COLUMN lens_details_json TEXT NULL;

UPDATE pos_sale_items item
JOIN products product ON product.id = item.product_id
SET item.sale_type = CASE
    WHEN LOWER(COALESCE(product.category, '')) LIKE '%contact lens%' THEN 'CONTACT_LENS'
    WHEN LOWER(COALESCE(product.category, '')) LIKE '%lens%' THEN 'LENS_ONLY'
    WHEN LOWER(COALESCE(product.category, '')) LIKE '%eyeglass%'
         OR LOWER(COALESCE(product.category, '')) LIKE '%power sunglasses%' THEN 'FRAME_AND_LENS'
    ELSE 'STANDARD'
END;

UPDATE pos_sale_items
SET sale_type = 'FRAME_ONLY'
WHERE LOWER(COALESCE(prescription_type, '')) = 'frame only';

UPDATE pos_sale_items
SET sale_type = 'CONTACT_LENS'
WHERE LOWER(COALESCE(lens_type, '')) = 'contact'
   OR LOWER(COALESCE(prescription_type, '')) = 'contact lens';
