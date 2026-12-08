ALTER TABLE customer_identity_registry
    ADD CONSTRAINT chk_customer_identity_id_format
    CHECK (customer_id REGEXP '^NMK-[0-9]{4}$');
