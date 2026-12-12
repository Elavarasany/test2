-- Gender is not applicable to Optical Lenses or Contact Lenses.
-- Keep existing values intact while allowing lens products to persist SQL NULL.
ALTER TABLE products
    MODIFY COLUMN gender VARCHAR(255) NULL;
