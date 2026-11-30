-- Permit cheque payments while preserving the existing supplier payment ledger.
ALTER TABLE supplier_payments
    DROP CHECK chk_supplier_payment_method,
    ADD CONSTRAINT chk_supplier_payment_method
        CHECK (payment_method IN ('CASH', 'BANK', 'UPI', 'CHEQUE', 'OTHER'));
