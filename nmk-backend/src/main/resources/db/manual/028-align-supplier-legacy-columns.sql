-- Align the legacy supplier columns with the current Supplier entity.
-- Existing supplier rows and all supplier foreign keys are preserved.
--
-- PRECONDITION: verify that every existing supplier has a non-blank phone before
-- applying this migration. The reviewed local database currently has zero suppliers.
-- Keep supplier_code and supplier_name for compatibility with older integrations,
-- but allow the current application to insert suppliers without populating them.

ALTER TABLE suppliers
    MODIFY COLUMN supplier_code VARCHAR(40) NULL,
    MODIFY COLUMN supplier_name VARCHAR(180) NULL,
    MODIFY COLUMN phone VARCHAR(30) NOT NULL;
