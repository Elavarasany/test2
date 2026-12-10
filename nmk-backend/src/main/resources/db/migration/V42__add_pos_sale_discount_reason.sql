ALTER TABLE pos_sales
    ADD COLUMN discount_reason VARCHAR(500) NULL AFTER discount_amount;
