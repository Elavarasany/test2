-- Repair the appointment booking mutex row for databases where V41's
-- table exists but its initial row is missing. Safe to run repeatedly.
CREATE TABLE IF NOT EXISTS appointment_booking_lock (
    id BIGINT NOT NULL,
    PRIMARY KEY (id)
) ENGINE=InnoDB;

INSERT IGNORE INTO appointment_booking_lock (id) VALUES (1);
