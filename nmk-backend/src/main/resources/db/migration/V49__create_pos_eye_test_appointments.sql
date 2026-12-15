CREATE TABLE pos_eye_test_appointments (
    id BIGINT NOT NULL AUTO_INCREMENT,
    location_id BIGINT NOT NULL,
    customer_name VARCHAR(150) NOT NULL,
    phone_normalized VARCHAR(10) NOT NULL,
    age INT NULL,
    appointment_type VARCHAR(20) NOT NULL,
    appointment_date DATE NOT NULL,
    appointment_time TIME NULL,
    status VARCHAR(20) NOT NULL,
    examiner VARCHAR(150) NULL,
    power_readings TEXT NULL,
    remarks VARCHAR(2000) NULL,
    created_by VARCHAR(100) NOT NULL,
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    KEY idx_pos_eye_test_phone_date (phone_normalized, appointment_date, id),
    KEY idx_pos_eye_test_location_date (location_id, appointment_date, status),
    CONSTRAINT fk_pos_eye_test_location FOREIGN KEY (location_id)
        REFERENCES inventory_locations(id),
    CONSTRAINT chk_pos_eye_test_type CHECK (appointment_type IN ('WALK_IN', 'SCHEDULED')),
    CONSTRAINT chk_pos_eye_test_status CHECK (status IN ('BOOKED', 'CHECKED_IN', 'COMPLETED', 'CANCELLED', 'NO_SHOW'))
);
