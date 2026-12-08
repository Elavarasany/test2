CREATE TABLE customer_identity_registry (
    customer_key CHAR(10) NOT NULL PRIMARY KEY,
    customer_id CHAR(8) NOT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uk_customer_identity_id UNIQUE (customer_id),
    CONSTRAINT chk_customer_identity_id_format
        CHECK (customer_id REGEXP '^NMK-[0-9]{4}

INSERT INTO customer_identity_registry (customer_key, customer_id)
SELECT customer_keys.customer_key,
       CONCAT('NMK-', LPAD(customer_keys.sequence_number, 4, '0'))
FROM (
    SELECT normalized_keys.customer_key,
           ROW_NUMBER() OVER (ORDER BY normalized_keys.customer_key) AS sequence_number
    FROM (
        SELECT DISTINCT RIGHT(REGEXP_REPLACE(COALESCE(o.phone, ''), '[^0-9]', ''), 10) AS customer_key
        FROM customer_orders o
        WHERE LENGTH(REGEXP_REPLACE(COALESCE(o.phone, ''), '[^0-9]', '')) >= 10

        UNION

        SELECT DISTINCT RIGHT(REGEXP_REPLACE(COALESCE(s.customer_phone, ''), '[^0-9]', ''), 10) AS customer_key
        FROM pos_sales s
        WHERE LENGTH(REGEXP_REPLACE(COALESCE(s.customer_phone, ''), '[^0-9]', '')) >= 10
    ) normalized_keys
) customer_keys;

CREATE TABLE customer_identity_sequence (
    id TINYINT NOT NULL PRIMARY KEY,
    next_value INT NOT NULL,
    CONSTRAINT chk_customer_identity_sequence_next_value
        CHECK (next_value BETWEEN 1 AND 10000)
) ENGINE=InnoDB;

INSERT INTO customer_identity_sequence (id, next_value)
SELECT 1, COUNT(*) + 1
FROM customer_identity_registry;

ALTER TABLE customer_orders
    ADD COLUMN customer_id CHAR(8) NULL;

ALTER TABLE pos_sales
    ADD COLUMN customer_id CHAR(8) NULL;

UPDATE customer_orders o
JOIN customer_identity_registry r
  ON r.customer_key = RIGHT(REGEXP_REPLACE(COALESCE(o.phone, ''), '[^0-9]', ''), 10)
SET o.customer_id = r.customer_id
WHERE LENGTH(REGEXP_REPLACE(COALESCE(o.phone, ''), '[^0-9]', '')) >= 10;

UPDATE pos_sales s
JOIN customer_identity_registry r
  ON r.customer_key = RIGHT(REGEXP_REPLACE(COALESCE(s.customer_phone, ''), '[^0-9]', ''), 10)
SET s.customer_id = r.customer_id
WHERE LENGTH(REGEXP_REPLACE(COALESCE(s.customer_phone, ''), '[^0-9]', '')) >= 10;

CREATE INDEX idx_customer_orders_customer_id ON customer_orders (customer_id);
CREATE INDEX idx_pos_sales_customer_id ON pos_sales (customer_id);
)
) ENGINE=InnoDB;

INSERT INTO customer_identity_registry (customer_key, customer_id)
SELECT customer_keys.customer_key,
       CONCAT('NMK-', LPAD(customer_keys.sequence_number, 4, '0'))
FROM (
    SELECT normalized_keys.customer_key,
           ROW_NUMBER() OVER (ORDER BY normalized_keys.customer_key) AS sequence_number
    FROM (
        SELECT DISTINCT RIGHT(REGEXP_REPLACE(COALESCE(o.phone, ''), '[^0-9]', ''), 10) AS customer_key
        FROM customer_orders o
        WHERE LENGTH(REGEXP_REPLACE(COALESCE(o.phone, ''), '[^0-9]', '')) >= 10

        UNION

        SELECT DISTINCT RIGHT(REGEXP_REPLACE(COALESCE(s.customer_phone, ''), '[^0-9]', ''), 10) AS customer_key
        FROM pos_sales s
        WHERE LENGTH(REGEXP_REPLACE(COALESCE(s.customer_phone, ''), '[^0-9]', '')) >= 10
    ) normalized_keys
) customer_keys;

CREATE TABLE customer_identity_sequence (
    id TINYINT NOT NULL PRIMARY KEY,
    next_value INT NOT NULL,
    CONSTRAINT chk_customer_identity_sequence_next_value
        CHECK (next_value BETWEEN 1 AND 10000)
) ENGINE=InnoDB;

INSERT INTO customer_identity_sequence (id, next_value)
SELECT 1, COUNT(*) + 1
FROM customer_identity_registry;

ALTER TABLE customer_orders
    ADD COLUMN customer_id CHAR(8) NULL;

ALTER TABLE pos_sales
    ADD COLUMN customer_id CHAR(8) NULL;

UPDATE customer_orders o
JOIN customer_identity_registry r
  ON r.customer_key = RIGHT(REGEXP_REPLACE(COALESCE(o.phone, ''), '[^0-9]', ''), 10)
SET o.customer_id = r.customer_id
WHERE LENGTH(REGEXP_REPLACE(COALESCE(o.phone, ''), '[^0-9]', '')) >= 10;

UPDATE pos_sales s
JOIN customer_identity_registry r
  ON r.customer_key = RIGHT(REGEXP_REPLACE(COALESCE(s.customer_phone, ''), '[^0-9]', ''), 10)
SET s.customer_id = r.customer_id
WHERE LENGTH(REGEXP_REPLACE(COALESCE(s.customer_phone, ''), '[^0-9]', '')) >= 10;

CREATE INDEX idx_customer_orders_customer_id ON customer_orders (customer_id);
CREATE INDEX idx_pos_sales_customer_id ON pos_sales (customer_id);
