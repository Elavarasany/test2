CREATE TABLE IF NOT EXISTS customer_identity_registry (
    customer_key CHAR(10) NOT NULL PRIMARY KEY,
    customer_id CHAR(8) NOT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uk_customer_identity_id UNIQUE (customer_id)
) ENGINE=InnoDB;

INSERT IGNORE INTO customer_identity_registry (customer_key, customer_id)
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

CREATE TABLE IF NOT EXISTS customer_identity_sequence (
    id TINYINT NOT NULL PRIMARY KEY,
    next_value INT NOT NULL,
    CONSTRAINT chk_customer_identity_sequence_next_value
        CHECK (next_value BETWEEN 1 AND 10000)
) ENGINE=InnoDB;

INSERT INTO customer_identity_sequence (id, next_value)
SELECT 1, COUNT(*) + 1
FROM customer_identity_registry
ON DUPLICATE KEY UPDATE next_value = GREATEST(next_value, VALUES(next_value));

-- Keep customer_id as the existing numeric FK. The public NMK identifier is separate.
SET @add_orders_nmk_customer_id = (
    SELECT IF(COUNT(*) = 0,
        'ALTER TABLE customer_orders ADD COLUMN nmk_customer_id CHAR(8) NULL',
        'SELECT 1')
    FROM information_schema.columns
    WHERE table_schema = DATABASE()
      AND table_name = 'customer_orders'
      AND column_name = 'nmk_customer_id'
);
PREPARE add_orders_nmk_customer_id_stmt FROM @add_orders_nmk_customer_id;
EXECUTE add_orders_nmk_customer_id_stmt;
DEALLOCATE PREPARE add_orders_nmk_customer_id_stmt;

SET @add_sales_nmk_customer_id = (
    SELECT IF(COUNT(*) = 0,
        'ALTER TABLE pos_sales ADD COLUMN nmk_customer_id CHAR(8) NULL',
        'SELECT 1')
    FROM information_schema.columns
    WHERE table_schema = DATABASE()
      AND table_name = 'pos_sales'
      AND column_name = 'nmk_customer_id'
);
PREPARE add_sales_nmk_customer_id_stmt FROM @add_sales_nmk_customer_id;
EXECUTE add_sales_nmk_customer_id_stmt;
DEALLOCATE PREPARE add_sales_nmk_customer_id_stmt;

-- Compare normalized phone keys as bytes so databases with mixed default
-- collations (for example unicode_ci and 0900_ai_ci) behave consistently.
UPDATE customer_orders o
JOIN customer_identity_registry r
  ON CAST(r.customer_key AS BINARY) =
     CAST(RIGHT(REGEXP_REPLACE(COALESCE(o.phone, ''), '[^0-9]', ''), 10) AS BINARY)
SET o.nmk_customer_id = r.customer_id
WHERE o.nmk_customer_id IS NULL
  AND LENGTH(REGEXP_REPLACE(COALESCE(o.phone, ''), '[^0-9]', '')) >= 10;

UPDATE pos_sales s
JOIN customer_identity_registry r
  ON CAST(r.customer_key AS BINARY) =
     CAST(RIGHT(REGEXP_REPLACE(COALESCE(s.customer_phone, ''), '[^0-9]', ''), 10) AS BINARY)
SET s.nmk_customer_id = r.customer_id
WHERE s.nmk_customer_id IS NULL
  AND LENGTH(REGEXP_REPLACE(COALESCE(s.customer_phone, ''), '[^0-9]', '')) >= 10;

SET @add_orders_nmk_index = (
    SELECT IF(COUNT(*) = 0,
        'CREATE INDEX idx_customer_orders_nmk_customer_id ON customer_orders (nmk_customer_id)',
        'SELECT 1')
    FROM information_schema.statistics
    WHERE table_schema = DATABASE()
      AND table_name = 'customer_orders'
      AND index_name = 'idx_customer_orders_nmk_customer_id'
);
PREPARE add_orders_nmk_index_stmt FROM @add_orders_nmk_index;
EXECUTE add_orders_nmk_index_stmt;
DEALLOCATE PREPARE add_orders_nmk_index_stmt;

SET @add_sales_nmk_index = (
    SELECT IF(COUNT(*) = 0,
        'CREATE INDEX idx_pos_sales_nmk_customer_id ON pos_sales (nmk_customer_id)',
        'SELECT 1')
    FROM information_schema.statistics
    WHERE table_schema = DATABASE()
      AND table_name = 'pos_sales'
      AND index_name = 'idx_pos_sales_nmk_customer_id'
);
PREPARE add_sales_nmk_index_stmt FROM @add_sales_nmk_index;
EXECUTE add_sales_nmk_index_stmt;
DEALLOCATE PREPARE add_sales_nmk_index_stmt;
