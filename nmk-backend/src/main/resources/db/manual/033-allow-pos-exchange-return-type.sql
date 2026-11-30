-- Expand POS return type to support exchange records.
-- Required for databases where migration 012 has already been applied.
-- Test on a disposable MySQL 8.4 restore before applying to production.
ALTER TABLE pos_returns
    DROP CHECK chk_pos_returns_type;

ALTER TABLE pos_returns
    ADD CONSTRAINT chk_pos_returns_type
    CHECK (return_type IN ('RETURN', 'VOID', 'EXCHANGE'));
