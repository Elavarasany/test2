# Phase 3 — Weighted-average costing rollout

## Scope

NMK is not GST-registered. Customer invoices remain ordinary non-GST business invoices; do not add GSTIN, HSN tax claims, CGST/SGST/IGST invoice totals, or statutory GST wording.

Inventory valuation uses location-and-variant weighted-average cost. Cost snapshots are stored on POS sale lines and paid online order lines. Restockable customer returns and exchanges reuse the original sale-line cost snapshot. Supplier returns and stock write-offs remove stock value at the current weighted average.

## Database migration

Migration `046-add-weighted-average-inventory-costing.sql` is a **manual MySQL migration**. It has been validated in CI against MySQL 8.4, but it has not been applied to NMK's live database.

1. Take and verify a restorable database backup.
2. Apply to a staging copy first.
3. Run the full backend integration/concurrency suite against staging.
4. Confirm the new columns exist on `inventory_balances`, `stock_movements`, `pos_sale_items`, `pos_return_items`, and `order_items`.
5. Only then schedule the production migration with a maintenance window and rollback plan.

Do not run the migration twice; it is intentionally a one-time schema change.

## Existing stock initialization

The migration intentionally leaves existing balances uninitialized. It does not assign zero cost or guess from selling price.

For every positive on-hand balance at each location:

1. Reconcile supplier receipt/purchase records and any posted landed-cost allocations.
2. Use the admin-authorized “Reconstruct from history” action when the movement ledger and source receipt documents reconcile. It supports legacy purchase-order goods receipts and direct GRNs, verifies receipt quantities and location, includes supplier-bill landed-cost allocations, and rejects unallocated or contradictory adjustments.
3. When every verified receipt predates every stock outflow, the resulting average is stable across those sales. The reconstruction backfills missing POS sale-line and paid online order-line cost snapshots only in that proven case.
4. If the source history is incomplete or contradictory, an ADMIN must enter the verified opening unit cost in POS → Inventory → Opening Cost Setup.
5. Use the supplier invoice / purchase records as the source and record the reason. Never use the retail selling price.
6. Both reconstruction and opening-cost initialization are location-and-variant specific, admin-authorized, idempotent, and written to the stock movement audit ledger. An initialized cost cannot be overwritten through the opening-cost action.

The application blocks stock removal from an uncosted positive balance. This is deliberate: a sale with unknown COGS must not silently create a false profit figure.

## Ongoing weighted-average formula

For a receipt with verified fully landed unit cost:

`new average = ((old quantity × old average) + (received quantity × landed unit cost)) / new quantity`

The stored average is rounded to four decimal places. Sale/consumption, supplier returns, and negative stock adjustments remove inventory value at the current average without changing the remaining average. Restockable customer returns add stock at the original sale-line cost. Damaged/discarded returns do not add stock value.

Supplier landed-cost allocations are capitalized into inventory. If stock-changing movements have occurred after a receipt, the allocation is rejected rather than silently rewriting the cost of goods already sold. That case requires a separate historical reconciliation before the landed-cost bill can be posted.

## Financial reporting

The costing report includes inventory valuation, POS and paid online sales COGS, processed online refunds, POS returns, net COGS, and gross profit. It exposes completeness indicators. Do not treat gross profit as final when historical sale or restock lines are still uncosted.

## Verification

The CI checks cover Java/Maven tests, MySQL 8.4 integration and concurrency tests, migration validation, frontend build/lint, and Playwright browser flows for POS checkout, RESTOCK returns, DAMAGED returns, exchanges, and financial reports. CI passing does not apply the manual migration or deploy either application.
