CREATE TABLE whatsapp_customer_consents (
    customer_key VARCHAR(10) NOT NULL PRIMARY KEY,
    phone_e164 VARCHAR(15) NOT NULL,
    opted_in BOOLEAN NOT NULL DEFAULT FALSE,
    consent_source VARCHAR(40) NOT NULL,
    consent_at TIMESTAMP NULL,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    INDEX idx_whatsapp_consent_phone (phone_e164)
);

CREATE TABLE whatsapp_bill_outbox (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    sale_id BIGINT NOT NULL,
    recipient_phone VARCHAR(15) NOT NULL,
    status VARCHAR(24) NOT NULL,
    provider_message_id VARCHAR(120) NULL,
    attempts INT NOT NULL DEFAULT 0,
    last_error VARCHAR(1000) NULL,
    next_attempt_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    sent_at TIMESTAMP NULL,
    delivered_at TIMESTAMP NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    CONSTRAINT uk_whatsapp_outbox_sale UNIQUE (sale_id),
    CONSTRAINT uk_whatsapp_provider_message UNIQUE (provider_message_id),
    CONSTRAINT fk_whatsapp_outbox_sale FOREIGN KEY (sale_id) REFERENCES pos_sales(id),
    INDEX idx_whatsapp_outbox_dispatch (status, next_attempt_at, attempts)
);
