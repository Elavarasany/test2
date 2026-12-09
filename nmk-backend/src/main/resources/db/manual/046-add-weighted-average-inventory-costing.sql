-- Weighted-average inventory costing foundation.
-- Apply to staging first. Existing balances remain explicitly uninitialized:
-- do not infer or assign a zero cost where purchase history is incomplete.
ALTER TABLE inventory_balances
    ADD COLUMN average_unit_cost DECIMAL(14,4) NULL,
    ADD COLUMN cost_initialized TINYINT(1) NOT NULL DEFAULT 0,
    ADD CONSTRAINT chk_inventory_balance_average_cost
        CHECK (average_unit_cost IS NULL OR average_unit_cost >= 0),
    ADD CONSTRAINT chk_inventory_balance_cost_initialized
        CHECK (cost_initialized = 0 OR average_unit_cost IS NOT NULL);

ALTER TABLE stock_movements
    ADD COLUMN unit_cost DECIMAL(14,4) NULL,
    ADD COLUMN inventory_value_delta DECIMAL(16,2) NULL,
    ADD CONSTRAINT chk_stock_movement_unit_cost
        CHECK (unit_cost IS NULL OR unit_cost >= 0);

ALTER TABLE pos_sale_items
    ADD COLUMN unit_cost_snapshot DECIMAL(14,4) NULL,
    ADD CONSTRAINT chk_pos_sale_item_cost_snapshot
        CHECK (unit_cost_snapshot IS NULL OR unit_cost_snapshot >= 0);

ALTER TABLE pos_return_items
    ADD COLUMN unit_cost_snapshot DECIMAL(14,4) NULL,
    ADD CONSTRAINT chk_pos_return_item_cost_snapshot
        CHECK (unit_cost_snapshot IS NULL OR unit_cost_snapshot >= 0);

ALTER TABLE order_items
    ADD COLUMN unit_cost_snapshot DECIMAL(14,4) NULL,
    ADD CONSTRAINT chk_order_item_cost_snapshot
        CHECK (unit_cost_snapshot IS NULL OR unit_cost_snapshot >= 0);
