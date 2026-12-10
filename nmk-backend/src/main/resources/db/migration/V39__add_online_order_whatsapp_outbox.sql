ALTER TABLE customer_orders MODIFY COLUMN tracking_number VARCHAR(2048) NULL;
ALTER TABLE customer_orders ADD COLUMN whatsapp_opt_in BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE customer_orders ADD COLUMN shipped_at DATETIME NULL;

CREATE TABLE online_order_whatsapp_outbox (
 id BIGINT NOT NULL AUTO_INCREMENT, order_id BIGINT NOT NULL, event_type VARCHAR(30) NOT NULL,
 event_key VARCHAR(100) NOT NULL, recipient_phone VARCHAR(20) NOT NULL, template_name VARCHAR(100) NOT NULL,
 template_language VARCHAR(20) NOT NULL DEFAULT 'en', parameter_1 VARCHAR(255) NOT NULL,
 parameter_2 VARCHAR(2048) NULL, parameter_3 VARCHAR(100) NULL, status VARCHAR(20) NOT NULL DEFAULT 'PENDING',
 attempts INT NOT NULL DEFAULT 0, next_attempt_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
 provider_message_id VARCHAR(100) NULL, last_error VARCHAR(1000) NULL, sent_at DATETIME NULL, delivered_at DATETIME NULL,
 created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
 updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
 PRIMARY KEY(id), UNIQUE KEY uk_online_order_whatsapp_event(event_key),
 KEY idx_online_order_whatsapp_due(status,next_attempt_at,id),
 CONSTRAINT fk_online_order_whatsapp_order FOREIGN KEY(order_id) REFERENCES customer_orders(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;