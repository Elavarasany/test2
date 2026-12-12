CREATE TABLE admin_notifications (
    id BIGINT NOT NULL AUTO_INCREMENT,
    admin_username VARCHAR(255) NOT NULL,
    notification_type VARCHAR(30) NOT NULL,
    title VARCHAR(180) NOT NULL,
    body VARCHAR(500) NOT NULL,
    target_path VARCHAR(500) NOT NULL,
    entity_id VARCHAR(100) NOT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    read_at TIMESTAMP NULL,
    PRIMARY KEY (id),
    INDEX idx_admin_notifications_unread (admin_username, read_at, notification_type, created_at),
    INDEX idx_admin_notifications_created (admin_username, created_at)
);

CREATE TABLE admin_push_subscriptions (
    id BIGINT NOT NULL AUTO_INCREMENT,
    admin_username VARCHAR(255) NOT NULL,
    endpoint TEXT NOT NULL,
    endpoint_hash CHAR(64) NOT NULL,
    p256dh VARCHAR(255) NOT NULL,
    auth VARCHAR(255) NOT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uk_admin_push_endpoint_hash (endpoint_hash),
    INDEX idx_admin_push_admin (admin_username)
);