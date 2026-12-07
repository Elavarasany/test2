ALTER TABLE whatsapp_bill_outbox
    ADD COLUMN invoice_image MEDIUMBLOB NULL AFTER recipient_phone,
    ADD COLUMN invoice_image_content_type VARCHAR(40) NULL AFTER invoice_image;
