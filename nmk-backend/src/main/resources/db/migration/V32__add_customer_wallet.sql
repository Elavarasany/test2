CREATE TABLE customer_wallet_accounts (
    customer_key VARCHAR(10) NOT NULL PRIMARY KEY,
    balance DECIMAL(12,2) NOT NULL DEFAULT 0.00,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    CONSTRAINT chk_customer_wallet_balance CHECK (balance >= 0)
);

CREATE TABLE customer_wallet_transactions (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    customer_key VARCHAR(10) NOT NULL,
    transaction_type VARCHAR(20) NOT NULL,
    amount DECIMAL(12,2) NOT NULL,
    reference_key VARCHAR(150) NOT NULL,
    sale_id BIGINT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uk_customer_wallet_reference UNIQUE (reference_key),
    INDEX idx_customer_wallet_customer_created (customer_key, created_at, id),
    CONSTRAINT fk_customer_wallet_transaction_sale FOREIGN KEY (sale_id) REFERENCES pos_sales(id)
);

ALTER TABLE pos_sales
    ADD COLUMN wallet_amount_earned DECIMAL(12,2) NOT NULL DEFAULT 0.00 AFTER balance_due,
    ADD COLUMN wallet_amount_redeemed DECIMAL(12,2) NOT NULL DEFAULT 0.00 AFTER wallet_amount_earned;
