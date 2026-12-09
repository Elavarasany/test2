-- Test-only counterpart of manual migration 045.
CREATE TABLE IF NOT EXISTS pos_invoice_sequences (
    financial_year VARCHAR(9) NOT NULL PRIMARY KEY,
    last_number BIGINT NOT NULL DEFAULT 0,
    updated_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP
);
