-- Optional user-facing label for manually entered supplier expenses.
-- bill_type remains OTHER for accounting rules; this label is descriptive only.
ALTER TABLE supplier_bills
    ADD COLUMN bill_type_label VARCHAR(80) NULL AFTER bill_type;
