-- Apply to a verified staging database first, then production during an approved migration window.
-- Stores operator decisions separately from the provider payload and processing error.

CREATE TABLE razorpay_webhook_review_actions (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    webhook_event_id BIGINT NOT NULL,
    actor_username VARCHAR(100) NOT NULL,
    action VARCHAR(30) NOT NULL,
    reason VARCHAR(500) NOT NULL,
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_webhook_review_action_event
        FOREIGN KEY (webhook_event_id) REFERENCES razorpay_webhook_events(id),
    INDEX idx_webhook_review_event_created (webhook_event_id, created_at)
) ENGINE=InnoDB;
