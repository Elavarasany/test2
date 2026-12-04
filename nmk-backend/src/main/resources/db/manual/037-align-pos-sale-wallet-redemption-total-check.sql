-- NMK Opticals
-- Migration 037: align POS sale total integrity with customer wallet redemption.
--
-- PRECONDITION: V32 customer-wallet schema is already applied and
-- pos_sales.wallet_amount_redeemed exists. The original 005 constraint did not
-- account for wallet redemption and rejects otherwise valid wallet-funded sales.
-- Review the target schema and rehearse on a disposable MySQL 8.4 clone first.
-- MySQL DDL implicitly commits; take and verify a backup before execution.
--
-- The net sale total is the subtotal after discount and wallet redemption.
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
