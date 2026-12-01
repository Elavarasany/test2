ALTER TABLE products
    ADD COLUMN archived_at DATETIME NULL,
    ADD COLUMN archive_reason VARCHAR(450) NULL,
    ADD COLUMN archived_stock_quantity INT NOT NULL DEFAULT 0;
