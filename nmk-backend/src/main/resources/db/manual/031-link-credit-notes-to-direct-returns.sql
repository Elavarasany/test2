-- Allow supplier credit notes to reference PO-independent supplier returns.
ALTER TABLE supplier_bill_credit_notes
    ADD COLUMN direct_supplier_return_id BIGINT NULL,
    ADD KEY idx_supplier_credit_notes_direct_return (direct_supplier_return_id),
    ADD CONSTRAINT fk_supplier_credit_note_direct_return
        FOREIGN KEY (direct_supplier_return_id) REFERENCES direct_supplier_returns(id);
