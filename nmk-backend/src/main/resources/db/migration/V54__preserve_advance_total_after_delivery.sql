ALTER TABLE pos_prescription_orders
    DROP CHECK chk_pos_prescription_order_amounts;

UPDATE pos_prescription_orders o
SET o.advance_total = (
    SELECT COALESCE(SUM(p.amount), 0)
    FROM pos_prescription_order_payments p
    WHERE p.order_id = o.id AND p.payment_type = 'ADVANCE'
)
WHERE o.status = 'DELIVERED';

ALTER TABLE pos_prescription_orders
    ADD CONSTRAINT chk_pos_prescription_order_amounts
    CHECK (
        subtotal >= 0
        AND discount_amount >= 0
        AND grand_total >= 0
        AND advance_total >= 0
        AND balance_due >= 0
        AND (
            (status = 'DELIVERED' AND balance_due = 0 AND advance_total <= grand_total)
            OR advance_total + balance_due = grand_total
        )
    );
