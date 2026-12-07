ALTER TABLE customer_orders
    ADD COLUMN checkout_idempotency_key VARCHAR(100) NULL,
    ADD COLUMN checkout_request_fingerprint VARCHAR(64) NULL;

CREATE UNIQUE INDEX uk_customer_orders_checkout_idempotency_key
    ON customer_orders (checkout_idempotency_key);
