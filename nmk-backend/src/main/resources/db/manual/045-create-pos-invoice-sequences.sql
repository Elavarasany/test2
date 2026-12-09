-- Sequential POS invoice series per Indian financial year (April to March).
-- Apply to staging first. Existing invoice numbers are preserved; only new POS sales use this series.
CREATE TABLE pos_invoice_sequences (
    financial_year VARCHAR(9) NOT NULL,
    last_number BIGINT NOT NULL DEFAULT 0,
    updated_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    PRIMARY KEY (financial_year),
    CONSTRAINT chk_pos_invoice_sequence_nonnegative CHECK (last_number >= 0)
) ENGINE=InnoDB;
