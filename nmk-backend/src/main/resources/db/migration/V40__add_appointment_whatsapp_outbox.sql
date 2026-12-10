ALTER TABLE appointments
    ADD COLUMN whatsapp_opt_in BOOLEAN NOT NULL DEFAULT FALSE;

CREATE TABLE appointment_whatsapp_outbox (
    id BIGINT NOT NULL AUTO_INCREMENT,
    appointment_id BIGINT NOT NULL,
    event_key VARCHAR(100) NOT NULL,
    recipient_phone VARCHAR(20) NOT NULL,
    template_name VARCHAR(100) NOT NULL,
    template_language VARCHAR(20) NOT NULL DEFAULT 'en',
    parameter_1 VARCHAR(255) NOT NULL,
    parameter_2 VARCHAR(100) NOT NULL,
    parameter_3 VARCHAR(100) NOT NULL,
    status VARCHAR(20) NOT NULL DEFAULT 'PENDING',
    attempts INT NOT NULL DEFAULT 0,
    next_attempt_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    provider_message_id VARCHAR(100) NULL,
    last_error VARCHAR(1000) NULL,
    sent_at DATETIME NULL,
    delivered_at DATETIME NULL,
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uk_appointment_whatsapp_event (event_key),
    KEY idx_appointment_whatsapp_due (status,next_attempt_at,id),
    KEY idx_appointment_whatsapp_message (provider_message_id),
    CONSTRAINT fk_appointment_whatsapp_appointment
        FOREIGN KEY (appointment_id) REFERENCES appointments(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
