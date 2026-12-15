ALTER TABLE pos_prescription_orders
    ADD COLUMN idempotency_key VARCHAR(150) NULL AFTER order_number,
    ADD COLUMN request_fingerprint CHAR(64) NULL AFTER idempotency_key;

UPDATE pos_prescription_orders
SET idempotency_key = CONCAT('LEGACY-PRESCRIPTION-', id),
    request_fingerprint = SHA2(CONCAT('LEGACY-PRESCRIPTION-', id), 256)
WHERE idempotency_key IS NULL OR request_fingerprint IS NULL;

ALTER TABLE pos_prescription_orders
    MODIFY COLUMN idempotency_key VARCHAR(150) NOT NULL,
    MODIFY COLUMN request_fingerprint CHAR(64) NOT NULL,
    ADD UNIQUE KEY uk_pos_prescription_order_idempotency (idempotency_key);
