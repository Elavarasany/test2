ALTER TABLE pos_sales
    ADD COLUMN balance_due DECIMAL(12, 2) NOT NULL DEFAULT 0.00 AFTER grand_total;
