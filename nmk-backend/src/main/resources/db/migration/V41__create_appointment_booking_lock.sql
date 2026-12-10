CREATE TABLE IF NOT EXISTS appointment_booking_lock (
    id BIGINT NOT NULL,
    PRIMARY KEY (id)
) ENGINE=InnoDB;

INSERT IGNORE INTO appointment_booking_lock (id) VALUES (1);
