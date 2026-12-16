CREATE TABLE pos_delivery_order_status_history (
    id BIGINT NOT NULL AUTO_INCREMENT,
    delivery_order_id BIGINT NOT NULL,
    from_status VARCHAR(20) NULL,
    to_status VARCHAR(20) NOT NULL,
    changed_by VARCHAR(100) NOT NULL,
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    KEY idx_pos_delivery_status_history (delivery_order_id, created_at, id),
    CONSTRAINT fk_pos_delivery_status_history_order FOREIGN KEY (delivery_order_id)
      REFERENCES pos_delivery_orders(id),
    CONSTRAINT chk_pos_delivery_status_history CHECK (to_status IN ('PENDING','FOR_DELIVERY','COMPLETED'))
);

INSERT INTO pos_delivery_orders
  (order_number, sale_id, location_id, customer_name, customer_phone, status,
   item_snapshot_json, prescription_snapshot_json, grand_total, paid_total, balance_due,
   created_by, updated_by, created_at, updated_at, completed_at)
SELECT CONCAT('NMK-DO-LEGACY-', o.id), s.id, s.location_id, s.customer_name, s.customer_phone,
       'COMPLETED',
       COALESCE(CAST(JSON_EXTRACT(o.item_snapshot_json, '$.displayItems') AS CHAR), '[]'),
       o.prescription_snapshot_json,
       s.grand_total, GREATEST(s.grand_total - s.balance_due, 0), s.balance_due,
       o.created_by, COALESCE(o.delivered_by, o.created_by), o.created_at,
       COALESCE(o.delivered_at, o.updated_at), COALESCE(o.delivered_at, o.updated_at)
FROM pos_prescription_orders o
JOIN pos_sales s ON s.id = o.sale_id
WHERE o.sale_id IS NOT NULL AND o.status = 'DELIVERED'
ON DUPLICATE KEY UPDATE sale_id = VALUES(sale_id);

INSERT INTO pos_delivery_order_status_history
  (delivery_order_id, from_status, to_status, changed_by, created_at)
SELECT d.id, NULL, 'COMPLETED', COALESCE(d.updated_by, d.created_by), d.created_at
FROM pos_delivery_orders d
LEFT JOIN pos_delivery_order_status_history h ON h.delivery_order_id = d.id
WHERE h.id IS NULL;
