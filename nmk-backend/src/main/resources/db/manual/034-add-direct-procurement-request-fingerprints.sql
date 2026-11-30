-- Persist request fingerprints for direct procurement idempotency.
-- Existing rows remain NULL because their original request payloads were not retained;
-- the application will refuse unverifiable legacy-key replays instead of silently returning an unrelated record.
ALTER TABLE direct_goods_receipts
    ADD COLUMN request_fingerprint CHAR(64) NULL AFTER idempotency_key;

ALTER TABLE direct_supplier_returns
    ADD COLUMN request_fingerprint CHAR(64) NULL AFTER idempotency_key;
