ALTER TABLE appointment_whatsapp_outbox
    ADD COLUMN parameter_4 VARCHAR(100) NOT NULL DEFAULT '' AFTER parameter_3;
