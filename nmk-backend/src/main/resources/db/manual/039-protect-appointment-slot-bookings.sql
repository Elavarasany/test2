-- Serialize writes to the single-store eye-test appointment calendar.
-- All booking, status-change and clear operations lock this row in a transaction.
CREATE TABLE IF NOT EXISTS appointment_booking_lock (
    id TINYINT NOT NULL PRIMARY KEY,
    lock_version BIGINT NOT NULL DEFAULT 0
) ENGINE=InnoDB;

INSERT INTO appointment_booking_lock (id, lock_version)
VALUES (1, 0)
ON DUPLICATE KEY UPDATE id = VALUES(id);
