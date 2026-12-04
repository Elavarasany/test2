-- Align POS sale total integrity with customer wallet redemption.
-- Requires V32 customer-wallet columns.
ALTER TABLE pos_sales
    DROP CHECK chk_pos_sales_amounts,
    ADD CONSTRAINT chk_pos_sales_amounts CHECK (
        subtotal >= 0
        AND discount_amount >= 0
        AND discount_amount <= subtotal
        AND wallet_amount_redeemed >= 0
        AND wallet_amount_redeemed <= subtotal - discount_amount
        AND grand_total >= 0
        AND grand_total = subtotal - discount_amount - wallet_amount_redeemed
    );
