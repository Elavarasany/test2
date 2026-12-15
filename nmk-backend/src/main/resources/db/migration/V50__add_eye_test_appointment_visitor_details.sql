ALTER TABLE pos_eye_test_appointments
    ADD COLUMN gender VARCHAR(30) NULL AFTER age,
    ADD COLUMN profession VARCHAR(100) NULL AFTER gender,
    ADD COLUMN address VARCHAR(1000) NULL AFTER profession;
