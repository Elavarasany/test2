
package nmk_backend.service;

import nmk_backend.entity.*;
import nmk_backend.exception.*;
import nmk_backend.repository.*;

import org.springframework.stereotype.Service;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import java.util.Objects;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Comparator;
import java.util.List;
import java.util.LinkedHashSet;
import java.util.Map;
import java.time.LocalDateTime;

@Service
public class InventoryService {

    private final InventoryLocationRepository locationRepository;
    private final ProductRepository productRepository;
    private final ProductVariantRepository variantRepository;
    private final InventoryBalanceRepository balanceRepository;
    private final StockMovementRepository movementRepository;

    @Autowired(required = false)
    private JdbcTemplate jdbcTemplate;

    public InventoryService(
            InventoryLocationRepository locationRepository,
            ProductRepository productRepository,
            ProductVariantRepository variantRepository,
            InventoryBalanceRepository balanceRepository,
            StockMovementRepository movementRepository
    ) {
        this.locationRepository = locationRepository;
        this.productRepository = productRepository;
        this.variantRepository = variantRepository;
        this.balanceRepository = balanceRepository;
        this.movementRepository = movementRepository;
    }

    @Transactional
    public InventoryBalance receiveStock(
            Long locationId, Long variantId, int quantity,
            String idempotencyKey, Long actorStaffId, String reason
    ) {
        return receiveStock(locationId, variantId, quantity,
                idempotencyKey, actorStaffId, reason, null, null);
    }

    @Transactional
    public InventoryBalance receiveStock(
            Long locationId, Long variantId, int quantity,
            String idempotencyKey, Long actorStaffId, String reason,
            String referenceType, Long referenceId
    ) {
        validateQuantity(quantity);
        return execute(locationId, variantId, quantity, idempotencyKey,
                actorStaffId, reason, "RECEIPT", quantity, 0, true,
                referenceType, referenceId);
    }

    @Transactional
    public InventoryBalance receiveStockByAdmin(Long locationId, Long variantId, int quantity,
            String idempotencyKey, Long actorAdminId, String reason) {
        return receiveStockByAdmin(locationId, variantId, quantity, idempotencyKey, actorAdminId, reason, null, null);
    }

    @Transactional
    public InventoryBalance receiveStockByAdmin(Long locationId, Long variantId, int quantity,
            String idempotencyKey, Long actorAdminId, String reason, String referenceType, Long referenceId) {
        validateQuantity(quantity);
        if (actorAdminId == null || actorAdminId <= 0) throw new InvalidInventoryOperationException("A valid admin identity is required");
        return execute(locationId, variantId, quantity, idempotencyKey, null, actorAdminId,
                reason, "RECEIPT", quantity, 0, true, referenceType, referenceId);
    }

    @Transactional
    public InventoryBalance receiveStockWithCost(
            Long locationId, Long variantId, int quantity, String idempotencyKey,
            Long actorStaffId, String reason, BigDecimal unitCost
    ) {
        validateQuantity(quantity);
        if (actorStaffId != null && actorStaffId <= 0) {
            throw new InvalidInventoryOperationException("A valid staff actor is required");
        }
        return execute(locationId, variantId, quantity, idempotencyKey,
                actorStaffId, null, reason, "RECEIPT", quantity, 0, true,
                null, null, unitCost);
    }

    @Transactional
    public InventoryBalance receiveStockByAdminWithCost(
            Long locationId, Long variantId, int quantity, String idempotencyKey,
            Long actorAdminId, String reason, String referenceType, Long referenceId,
            BigDecimal unitCost
    ) {
        validateQuantity(quantity);
        validateAdminActor(actorAdminId);
        validateUnitCost(unitCost);
        return execute(locationId, variantId, quantity, idempotencyKey,
                null, actorAdminId, reason, "RECEIPT", quantity, 0, true,
                referenceType, referenceId, unitCost);
    }

    @Transactional
    public InventoryBalance restockCustomerReturnByAdminWithCost(
            Long locationId, Long variantId, int quantity, String idempotencyKey,
            Long actorAdminId, String reason, Long returnId, BigDecimal originalUnitCost
    ) {
        validateQuantity(quantity);
        validateAdminActor(actorAdminId);
        validateUnitCost(originalUnitCost);
        if (reason == null || reason.isBlank() || reason.trim().length() > 500 || returnId == null || returnId <= 0) {
            throw new InvalidInventoryOperationException("A valid return reference and reason are required");
        }
        return execute(locationId, variantId, quantity, idempotencyKey,
                null, actorAdminId, reason.trim(), "CUSTOMER_RETURN_RESTOCK", quantity, 0,
                false, "POS_RETURN", returnId, originalUnitCost);
    }

    @Transactional(readOnly = true)
    public BigDecimal getAverageUnitCost(Long locationId, Long variantId) {
        validateIds(locationId, variantId);
        InventoryBalance balance = balanceRepository.findByLocationIdAndVariantId(locationId, variantId)
                .orElseThrow(() -> new InventoryNotFoundException("Inventory balance not found"));
        if (!balance.getCostInitialized() || balance.getAverageUnitCost() == null) {
            throw new InvalidInventoryOperationException(
                    "Inventory cost is not initialized for this location and variant. An admin must reconcile opening cost before sale."
            );
        }
        return balance.getAverageUnitCost();
    }

    private void validateUnitCost(BigDecimal unitCost) {
        if (unitCost == null || unitCost.signum() <= 0 || unitCost.scale() > 4 || unitCost.precision() > 14) {
            throw new InvalidInventoryOperationException("A positive unit cost with at most four decimal places is required");
        }
    }

    @Transactional
    public InventoryBalance reserveStock(
            Long locationId, Long variantId, int quantity,
            String idempotencyKey, Long actorStaffId, String reason
    ) {
        return reserveStock(locationId, variantId, quantity,
                idempotencyKey, actorStaffId, reason, null, null);
    }

    @Transactional
    public InventoryBalance reserveStock(
            Long locationId, Long variantId, int quantity,
            String idempotencyKey, Long actorStaffId, String reason,
            String referenceType, Long referenceId
    ) {
        validateQuantity(quantity);
        return execute(locationId, variantId, quantity, idempotencyKey,
                actorStaffId, reason, "RESERVATION", 0, quantity, false,
                referenceType, referenceId);
    }

    @Transactional
    public InventoryBalance releaseReservation(
            Long locationId, Long variantId, int quantity,
            String idempotencyKey, Long actorStaffId, String reason
    ) {
        return releaseReservation(locationId, variantId, quantity,
                idempotencyKey, actorStaffId, reason, null, null);
    }

    @Transactional
    public InventoryBalance releaseReservation(
            Long locationId, Long variantId, int quantity,
            String idempotencyKey, Long actorStaffId, String reason,
            String referenceType, Long referenceId
    ) {
        validateQuantity(quantity);
        return execute(locationId, variantId, quantity, idempotencyKey,
                actorStaffId, reason, "RELEASE", 0, -quantity, false,
                referenceType, referenceId);
    }

    @Transactional
    public InventoryBalance consumeReservation(
            Long locationId, Long variantId, int quantity,
            String idempotencyKey, Long actorStaffId, String reason
    ) {
        return consumeReservation(locationId, variantId, quantity,
                idempotencyKey, actorStaffId, reason, null, null);
    }

    @Transactional
    public InventoryBalance consumeReservation(
            Long locationId, Long variantId, int quantity,
            String idempotencyKey, Long actorStaffId, String reason,
            String referenceType, Long referenceId
    ) {
        validateQuantity(quantity);
        return execute(locationId, variantId, quantity, idempotencyKey,
                actorStaffId, reason, "CONSUMPTION", -quantity, -quantity,
                false, referenceType, referenceId);
    }

    @Transactional
    public InventoryBalance sellStock(
            Long locationId, Long variantId, int quantity,
            String idempotencyKey, Long actorStaffId, String reason,
            String referenceType, Long referenceId
    ) {
        validateQuantity(quantity);

        return execute(
                locationId,
                variantId,
                quantity,
                idempotencyKey,
                actorStaffId,
                reason,
                "SALE",
                -quantity,
                0,
                false,
                referenceType,
                referenceId
        );
    }

    @Transactional
    public InventoryBalance sellStockByAdmin(
            Long locationId, Long variantId, int quantity,
            String idempotencyKey, Long actorAdminId, String reason,
            String referenceType, Long referenceId
    ) {
        validateQuantity(quantity);
        validateAdminActor(actorAdminId);
        return execute(locationId, variantId, quantity, idempotencyKey,
                null, actorAdminId, reason, "SALE", -quantity, 0,
                false, referenceType, referenceId);
    }

    @Transactional
    public InventoryBalance applyLandedCostAllocation(
            Long locationId, Long variantId, BigDecimal allocatedAmount,
            String idempotencyKey, Long actorAdminId, String reason,
            String receiptReferenceType, Long receiptId,
            java.time.LocalDateTime receiptCreatedAt
    ) {
        validateIds(locationId, variantId);
        validateAdminActor(actorAdminId);
        if (allocatedAmount == null || allocatedAmount.signum() <= 0 || allocatedAmount.scale() > 2) {
            throw new InvalidInventoryOperationException("Allocated landed cost must be a positive amount with at most two decimals");
        }
        String key = validateAndNormalizeIdempotencyKey(idempotencyKey);
        if (reason == null || reason.isBlank() || reason.trim().length() > 500
                || receiptId == null || receiptId <= 0 || receiptCreatedAt == null
                || !List.of("GOODS_RECEIPT", "DIRECT_GOODS_RECEIPT").contains(receiptReferenceType)) {
            throw new InvalidInventoryOperationException("A valid receipt reference and reason are required");
        }

        InventoryLocation location = locationRepository.findByIdForUpdate(locationId)
                .orElseThrow(() -> new InventoryNotFoundException("Inventory location not found"));
        Long productId = variantRepository.findProductIdByVariantId(variantId)
                .orElseThrow(() -> new InventoryNotFoundException("Product variant not found"));
        productRepository.findByIdForUpdate(productId)
                .orElseThrow(() -> new InventoryNotFoundException("Parent product not found"));
        ProductVariant variant = variantRepository.findByIdForUpdate(variantId)
                .orElseThrow(() -> new InventoryNotFoundException("Product variant not found"));
        InventoryBalance balance = balanceRepository.findByLocationAndVariantForUpdate(locationId, variantId)
                .orElseThrow(() -> new InventoryNotFoundException("Inventory balance not found"));

        var previous = movementRepository.findByIdempotencyKey(key);
        if (previous.isPresent()) {
            StockMovement movement = previous.get();
            if (!"LANDED_COST_ADJUSTMENT".equals(movement.getMovementType())
                    || !Objects.equals(movement.getLocation().getId(), locationId)
                    || !Objects.equals(movement.getVariant().getId(), variantId)
                    || movement.getInventoryValueDelta() == null
                    || movement.getInventoryValueDelta().compareTo(allocatedAmount.setScale(2, RoundingMode.HALF_UP)) != 0
                    || !Objects.equals(movement.getReferenceType(), "LANDED_COST_ALLOCATION")) {
                throw new InventoryConflictException("Landed-cost idempotency key was already used for another operation");
            }
            return balance;
        }
        if (balance.getOnHandQuantity() <= 0 || !balance.getCostInitialized()
                || balance.getAverageUnitCost() == null) {
            throw new InvalidInventoryOperationException("Landed cost cannot be capitalized until the receipt stock has a verified opening cost");
        }
        long subsequentMovements = movementRepository.countStockChangingMovementsAfterReceipt(
                locationId, variantId, receiptCreatedAt, receiptReferenceType, receiptId
        );
        if (subsequentMovements > 0) {
            throw new InventoryConflictException(
                    "Landed cost must be allocated before this variant is sold, returned, adjusted, or received again. Reconcile the historical cost impact before posting this bill."
            );
        }

        BigDecimal perUnitIncrease = allocatedAmount.divide(
                BigDecimal.valueOf(balance.getOnHandQuantity()), 4, RoundingMode.HALF_UP
        );
        balance.setAverageUnitCost(balance.getAverageUnitCost().add(perUnitIncrease).setScale(4, RoundingMode.HALF_UP));
        balanceRepository.saveAndFlush(balance);

        StockMovement movement = new StockMovement();
        movement.setLocation(location);
        movement.setVariant(variant);
        movement.setMovementType("LANDED_COST_ADJUSTMENT");
        movement.setQuantityDelta(0);
        movement.setReservedDelta(0);
        movement.setOnHandAfter(balance.getOnHandQuantity());
        movement.setReservedAfter(balance.getReservedQuantity());
        movement.setReferenceType("LANDED_COST_ALLOCATION");
        movement.setReferenceId(receiptId);
        movement.setIdempotencyKey(key);
        movement.setActorAdminId(actorAdminId);
        movement.setReason(reason.trim());
        movement.setUnitCost(perUnitIncrease);
        movement.setInventoryValueDelta(allocatedAmount.setScale(2, RoundingMode.HALF_UP));
        movementRepository.saveAndFlush(movement);
        return balance;
    }

    /**
     * Reconstructs a legacy balance only when the complete movement ledger proves
     * that every positive stock movement is a costed receipt, all receipts precede
     * every stock outflow, and the ledger quantity exactly reconciles to on-hand.
     * Ambiguous legacy adjustments/returns are deliberately rejected.
     */
    @Transactional
    public InventoryBalance reconstructHistoricalCostFromLedger(
            Long locationId, Long variantId, String idempotencyKey,
            Long actorAdminId, String reason
    ) {
        validateIds(locationId, variantId);
        validateAdminActor(actorAdminId);
        String key = validateAndNormalizeIdempotencyKey(idempotencyKey);
        if (reason == null || reason.isBlank() || reason.trim().length() > 500) {
            throw new InvalidInventoryOperationException("A historical cost reconstruction reason is required");
        }

        InventoryLocation location = locationRepository.findByIdForUpdate(locationId)
                .orElseThrow(() -> new InventoryNotFoundException("Inventory location not found"));
        Long productId = variantRepository.findProductIdByVariantId(variantId)
                .orElseThrow(() -> new InventoryNotFoundException("Product variant not found"));
        productRepository.findByIdForUpdate(productId)
                .orElseThrow(() -> new InventoryNotFoundException("Parent product not found"));
        ProductVariant variant = variantRepository.findByIdForUpdate(variantId)
                .orElseThrow(() -> new InventoryNotFoundException("Product variant not found"));
        InventoryBalance balance = balanceRepository.findByLocationAndVariantForUpdate(locationId, variantId)
                .orElseThrow(() -> new InventoryNotFoundException("Inventory balance not found"));

        var previous = movementRepository.findByIdempotencyKey(key);
        if (previous.isPresent()) {
            StockMovement movement = previous.get();
            if (!"COST_RECONSTRUCTION".equals(movement.getMovementType())
                    || !Objects.equals(movement.getLocation().getId(), locationId)
                    || !Objects.equals(movement.getVariant().getId(), variantId)
                    || !Objects.equals(movement.getReason(), reason.trim())) {
                throw new InventoryConflictException("Cost reconstruction idempotency key was already used for another operation");
            }
            return balance;
        }
        if (balance.getCostInitialized()) {
            throw new InventoryConflictException("Inventory cost is already initialized");
        }
        if (balance.getOnHandQuantity() == null || balance.getOnHandQuantity() <= 0) {
            throw new InvalidInventoryOperationException("Historical reconstruction requires positive on-hand stock");
        }

        List<StockMovement> ledger = new java.util.ArrayList<>(
                movementRepository.findByLocationIdAndVariantIdOrderByCreatedAtDesc(locationId, variantId)
        );
        ledger.sort(Comparator
                .comparing(StockMovement::getCreatedAt, Comparator.nullsLast(Comparator.naturalOrder()))
                .thenComparing(StockMovement::getId, Comparator.nullsLast(Comparator.naturalOrder())));
        if (ledger.isEmpty() || ledger.stream().anyMatch(m -> m.getCreatedAt() == null
                || m.getQuantityDelta() == null || m.getOnHandAfter() == null)) {
            throw new InvalidInventoryOperationException("Historical stock ledger is incomplete; enter a verified opening cost manually");
        }

        int replayedOnHand = 0;
        int totalReceiptQuantity = 0;
        BigDecimal totalReceiptValue = BigDecimal.ZERO;
        boolean stockOutflowStarted = false;
        for (StockMovement movement : ledger) {
            int delta = movement.getQuantityDelta();
            String type = movement.getMovementType();
            if (delta > 0) {
                if (!"RECEIPT".equals(type) || stockOutflowStarted) {
                    throw new InvalidInventoryOperationException(
                            "Ledger contains a positive adjustment, return, or receipt after stock was issued; use admin opening-cost reconciliation"
                    );
                }
                BigDecimal verifiedReceiptCost = movement.getUnitCost();
                if (verifiedReceiptCost == null || verifiedReceiptCost.signum() <= 0) {
                    verifiedReceiptCost = resolveVerifiedLegacyReceiptCost(movement, delta);
                }
                if (verifiedReceiptCost == null || verifiedReceiptCost.signum() <= 0) {
                    throw new InvalidInventoryOperationException(
                            "Receipt cost cannot be proven from its source document and landed-cost allocation; use admin opening-cost reconciliation"
                    );
                }
                totalReceiptQuantity = Math.addExact(totalReceiptQuantity, delta);
                totalReceiptValue = totalReceiptValue.add(
                        verifiedReceiptCost.multiply(BigDecimal.valueOf(delta))
                );
            } else if (delta < 0) {
                stockOutflowStarted = true;
                if (!List.of("SALE", "CONSUMPTION", "SUPPLIER_RETURN", "COUNT_VARIANCE", "ADJUSTMENT")
                        .contains(type)) {
                    throw new InvalidInventoryOperationException(
                            "Ledger contains an unsupported stock decrease; use admin opening-cost reconciliation"
                    );
                }
            }
            replayedOnHand = Math.addExact(replayedOnHand, delta);
            if (replayedOnHand < 0 || replayedOnHand != movement.getOnHandAfter()) {
                throw new InvalidInventoryOperationException(
                        "Historical movement quantities do not reconcile; use admin opening-cost reconciliation"
                );
            }
        }
        if (totalReceiptQuantity <= 0 || replayedOnHand != balance.getOnHandQuantity()) {
            throw new InvalidInventoryOperationException(
                    "Historical receipt quantities do not reconcile to current on-hand stock; use admin opening-cost reconciliation"
            );
        }

        BigDecimal averageCost = totalReceiptValue.divide(
                BigDecimal.valueOf(totalReceiptQuantity), 4, RoundingMode.HALF_UP
        );
        validateUnitCost(averageCost);
        balance.setAverageUnitCost(averageCost);
        balance.setCostInitialized(true);
        balanceRepository.saveAndFlush(balance);

        // All verified receipts were proven to precede every stock outflow above.
        // Therefore the weighted average is stable for each historical sale in this
        // location/variant, and missing snapshots can be backfilled without guessing.
        if (jdbcTemplate != null) {
            LocalDateTime firstReceiptAt = ledger.stream()
                    .filter(m -> m.getQuantityDelta() != null && m.getQuantityDelta() > 0)
                    .map(StockMovement::getCreatedAt)
                    .min(Comparator.naturalOrder())
                    .orElseThrow(() -> new InvalidInventoryOperationException("No verified receipt timestamp is available"));
            jdbcTemplate.update("""
                    UPDATE pos_sale_items
                    SET unit_cost_snapshot = ?
                    WHERE variant_id = ? AND unit_cost_snapshot IS NULL
                      AND sale_id IN (
                          SELECT id FROM pos_sales
                          WHERE location_id = ? AND created_at >= ?
                      )
                    """, averageCost, variantId, locationId, firstReceiptAt);
            jdbcTemplate.update("""
                    UPDATE order_items
                    SET unit_cost_snapshot = ?
                    WHERE variant_id = ? AND unit_cost_snapshot IS NULL
                      AND order_id IN (
                          SELECT id FROM customer_orders
                          WHERE inventory_location_id = ? AND order_date >= ?
                            AND payment_status = 'PAID'
                      )
                    """, averageCost, variantId, locationId, firstReceiptAt);
        }

        StockMovement audit = new StockMovement();
        audit.setLocation(location);
        audit.setVariant(variant);
        audit.setMovementType("COST_RECONSTRUCTION");
        audit.setQuantityDelta(0);
        audit.setReservedDelta(0);
        audit.setOnHandAfter(balance.getOnHandQuantity());
        audit.setReservedAfter(balance.getReservedQuantity());
        audit.setUnitCost(averageCost);
        audit.setInventoryValueDelta(averageCost.multiply(BigDecimal.valueOf(balance.getOnHandQuantity()))
                .setScale(2, RoundingMode.HALF_UP));
        audit.setReferenceType("COST_RECONSTRUCTION");
        audit.setReferenceId(balance.getId());
        audit.setIdempotencyKey(key);
        audit.setActorAdminId(actorAdminId);
        audit.setReason(reason.trim());
        movementRepository.saveAndFlush(audit);
        return balance;
    }

    @Transactional

    /**
     * Recover a missing movement unit cost only from its immutable source receipt.
     * Inconsistent quantities, cancelled receipts, and unreconciled bill adjustments
     * are rejected rather than silently guessed.
     */
    private BigDecimal resolveVerifiedLegacyReceiptCost(StockMovement movement, int movementQuantity) {
        if (jdbcTemplate == null || movement.getReferenceId() == null) {
            throw new InvalidInventoryOperationException("Legacy receipt source cannot be inspected; use admin opening-cost reconciliation");
        }
        Long variantId = movement.getVariant().getId();
        Long locationId = movement.getLocation().getId();
        if ("GOODS_RECEIPT".equals(movement.getReferenceType())) {
            List<Map<String, Object>> rows = jdbcTemplate.queryForList("""
                    SELECT gri.id AS item_id, gri.quantity, gri.unit_cost,
                           po.id AS purchase_order_id, po.location_id
                    FROM goods_receipt_items gri
                    JOIN goods_receipts gr ON gr.id = gri.goods_receipt_id
                    JOIN purchase_orders po ON po.id = gr.purchase_order_id
                    JOIN purchase_order_items poi ON poi.id = gri.purchase_order_item_id
                    WHERE gr.id = ? AND poi.variant_id = ?
                    """, movement.getReferenceId(), variantId);
            if (rows.size() != 1) throw new InvalidInventoryOperationException("Purchase receipt does not identify exactly one matching variant line");
            Map<String, Object> row = rows.get(0);
            int quantity = ((Number) row.get("quantity")).intValue();
            if (quantity != movementQuantity || ((Number) row.get("location_id")).longValue() != locationId) {
                throw new InvalidInventoryOperationException("Purchase receipt quantity or location does not match the stock ledger");
            }
            BigDecimal baseCost = decimal(row.get("unit_cost"));
            if (baseCost.signum() <= 0) throw new InvalidInventoryOperationException("Purchase receipt has no verified positive unit cost");
            long purchaseOrderId = ((Number) row.get("purchase_order_id")).longValue();
            List<Map<String, Object>> bills = jdbcTemplate.queryForList("""
                    SELECT b.id, b.cgst, b.sgst, b.igst, b.discount, b.charges,
                           COALESCE(SUM(a.allocated_amount), 0) AS allocated_amount
                    FROM supplier_bills b
                    LEFT JOIN supplier_bill_landed_cost_allocations a ON a.supplier_bill_id = b.id
                    WHERE b.purchase_order_id = ? AND b.status = 'POSTED'
                    GROUP BY b.id, b.cgst, b.sgst, b.igst, b.discount, b.charges
                    """, purchaseOrderId);
            for (Map<String, Object> bill : bills) {
                BigDecimal adjustment = decimal(bill.get("cgst")).add(decimal(bill.get("sgst")))
                        .add(decimal(bill.get("igst"))).add(decimal(bill.get("charges")))
                        .subtract(decimal(bill.get("discount")));
                if (adjustment.compareTo(decimal(bill.get("allocated_amount"))) != 0) {
                    throw new InvalidInventoryOperationException("A supplier bill has unallocated or unreconciled landed costs; use admin opening-cost reconciliation");
                }
            }
            Long itemId = ((Number) row.get("item_id")).longValue();
            BigDecimal allocation = jdbcTemplate.queryForObject(
                    "SELECT COALESCE(SUM(allocated_amount),0) FROM supplier_bill_landed_cost_allocations WHERE goods_receipt_item_id = ?",
                    BigDecimal.class, itemId);
            return baseCost.add(decimal(allocation).divide(BigDecimal.valueOf(quantity), 4, RoundingMode.HALF_UP))
                    .setScale(4, RoundingMode.HALF_UP);
        }
        if ("DIRECT_GOODS_RECEIPT".equals(movement.getReferenceType())) {
            List<Map<String, Object>> headers = jdbcTemplate.queryForList("""
                    SELECT location_id, status, cgst, sgst, igst, discount, charges
                    FROM direct_goods_receipts WHERE id = ?
                    """, movement.getReferenceId());
            if (headers.size() != 1 || !"CONFIRMED".equals(String.valueOf(headers.get(0).get("status")))
                    || ((Number) headers.get(0).get("location_id")).longValue() != locationId) {
                throw new InvalidInventoryOperationException("Direct goods receipt is missing, unconfirmed, or belongs to another location");
            }
            List<Map<String, Object>> lines = jdbcTemplate.queryForList(
                    "SELECT id, variant_id, accepted_quantity, unit_cost FROM direct_goods_receipt_items WHERE receipt_id = ? ORDER BY id",
                    movement.getReferenceId());
            BigDecimal goodsSubtotal = BigDecimal.ZERO;
            for (Map<String, Object> line : lines) {
                int accepted = ((Number) line.get("accepted_quantity")).intValue();
                if (accepted > 0) goodsSubtotal = goodsSubtotal.add(decimal(line.get("unit_cost")).multiply(BigDecimal.valueOf(accepted)));
            }
            if (goodsSubtotal.signum() <= 0) throw new InvalidInventoryOperationException("Direct goods receipt has no accepted goods value");
            Map<String, Object> header = headers.get(0);
            BigDecimal adjustments = decimal(header.get("cgst")).add(decimal(header.get("sgst")))
                    .add(decimal(header.get("igst"))).add(decimal(header.get("charges")))
                    .subtract(decimal(header.get("discount")));
            List<Map<String, Object>> acceptedLines = lines.stream()
                    .filter(line -> ((Number) line.get("accepted_quantity")).intValue() > 0).toList();
            BigDecimal allocated = BigDecimal.ZERO;
            BigDecimal matchingCost = null;
            for (int index = 0; index < acceptedLines.size(); index++) {
                Map<String, Object> line = acceptedLines.get(index);
                int accepted = ((Number) line.get("accepted_quantity")).intValue();
                BigDecimal baseLine = decimal(line.get("unit_cost")).multiply(BigDecimal.valueOf(accepted));
                BigDecimal share;
                if (index == acceptedLines.size() - 1) share = adjustments.subtract(allocated);
                else {
                    share = adjustments.multiply(baseLine).divide(goodsSubtotal, 8, RoundingMode.HALF_UP);
                    allocated = allocated.add(share);
                }
                Long receiptItemId = ((Number) line.get("id")).longValue();
                BigDecimal laterAllocation = jdbcTemplate.queryForObject(
                        "SELECT COALESCE(SUM(allocated_amount),0) FROM supplier_bill_landed_cost_allocations WHERE direct_goods_receipt_item_id = ?",
                        BigDecimal.class, receiptItemId);
                BigDecimal landedUnit = baseLine.add(share).add(decimal(laterAllocation))
                        .divide(BigDecimal.valueOf(accepted), 4, RoundingMode.HALF_UP);
                if (((Number) line.get("variant_id")).longValue() == variantId) {
                    if (accepted != movementQuantity || landedUnit.signum() <= 0) {
                        throw new InvalidInventoryOperationException("Direct goods receipt quantity or landed cost is invalid");
                    }
                    matchingCost = landedUnit;
                }
            }
            if (matchingCost == null) throw new InvalidInventoryOperationException("Direct goods receipt has no matching accepted variant line");
            return matchingCost;
        }
        throw new InvalidInventoryOperationException("Legacy receipt movement has no supported source document; use admin opening-cost reconciliation");
    }

    private BigDecimal decimal(Object value) {
        return value == null ? BigDecimal.ZERO : new BigDecimal(String.valueOf(value));
    }

    @Transactional
    public InventoryBalance initializeOpeningCost(
            Long locationId, Long variantId, BigDecimal unitCost,
            String idempotencyKey, Long actorAdminId, String reason
    ) {
        validateIds(locationId, variantId);
        validateAdminActor(actorAdminId);
        validateUnitCost(unitCost);
        String key = validateAndNormalizeIdempotencyKey(idempotencyKey);
        if (reason == null || reason.isBlank() || reason.trim().length() > 500) {
            throw new InvalidInventoryOperationException("An opening-cost reconciliation reason is required");
        }
        InventoryLocation location = locationRepository.findByIdForUpdate(locationId)
                .orElseThrow(() -> new InventoryNotFoundException("Inventory location not found"));
        Long productId = variantRepository.findProductIdByVariantId(variantId)
                .orElseThrow(() -> new InventoryNotFoundException("Product variant not found"));
        productRepository.findByIdForUpdate(productId)
                .orElseThrow(() -> new InventoryNotFoundException("Parent product not found"));
        ProductVariant variant = variantRepository.findByIdForUpdate(variantId)
                .orElseThrow(() -> new InventoryNotFoundException("Product variant not found"));
        InventoryBalance balance = balanceRepository.findByLocationAndVariantForUpdate(locationId, variantId)
                .orElseThrow(() -> new InventoryNotFoundException("Inventory balance not found"));
        var previous = movementRepository.findByIdempotencyKey(key);
        if (previous.isPresent()) {
            StockMovement movement = previous.get();
            if (!"COST_INITIALIZATION".equals(movement.getMovementType())
                    || !Objects.equals(movement.getLocation().getId(), locationId)
                    || !Objects.equals(movement.getVariant().getId(), variantId)
                    || movement.getUnitCost() == null
                    || movement.getUnitCost().compareTo(unitCost.setScale(4, RoundingMode.HALF_UP)) != 0
                    || !Objects.equals(movement.getReason(), reason.trim())) {
                throw new InventoryConflictException("Opening-cost idempotency key was already used for another operation");
            }
            return balance;
        }
        if (balance.getOnHandQuantity() <= 0) {
            throw new InvalidInventoryOperationException("Opening cost can only be initialized for a positive on-hand balance");
        }
        if (balance.getCostInitialized()) {
            throw new InventoryConflictException("Opening cost is already initialized; use an audited cost correction workflow");
        }
        balance.setAverageUnitCost(unitCost.setScale(4, RoundingMode.HALF_UP));
        balance.setCostInitialized(true);
        balanceRepository.saveAndFlush(balance);

        StockMovement movement = new StockMovement();
        movement.setLocation(location);
        movement.setVariant(variant);
        movement.setMovementType("COST_INITIALIZATION");
        movement.setQuantityDelta(0);
        movement.setReservedDelta(0);
        movement.setOnHandAfter(balance.getOnHandQuantity());
        movement.setReservedAfter(balance.getReservedQuantity());
        movement.setReferenceType("OPENING_COST");
        movement.setReferenceId(balance.getId());
        movement.setIdempotencyKey(key);
        movement.setActorAdminId(actorAdminId);
        movement.setReason(reason.trim());
        movement.setUnitCost(balance.getAverageUnitCost());
        movement.setInventoryValueDelta(balance.getAverageUnitCost()
                .multiply(BigDecimal.valueOf(balance.getOnHandQuantity())).setScale(2, RoundingMode.HALF_UP));
        movementRepository.saveAndFlush(movement);
        return balance;
    }

    @Transactional
    public InventoryBalance updateReorderLevel(
            Long locationId, Long variantId, int reorderLevel,
            String actorUsername
    ) {
        if (locationId == null || locationId <= 0 || variantId == null || variantId <= 0) {
            throw new InvalidInventoryOperationException("A valid location and product variant are required");
        }
        if (reorderLevel < 0 || reorderLevel > 1_000_000) {
            throw new InvalidInventoryOperationException("Reorder level must be between 0 and 1,000,000");
        }
        if (actorUsername == null || actorUsername.isBlank()) {
            throw new InvalidInventoryOperationException("An authenticated staff username is required");
        }

        InventoryLocation location = locationRepository.findByIdForUpdate(locationId)
                .orElseThrow(() -> new InventoryNotFoundException("Inventory location was not found"));
        if (!location.isActive()) {
            throw new InvalidInventoryOperationException("Inventory location is inactive");
        }
        ProductVariant variant = variantRepository.findById(variantId)
                .orElseThrow(() -> new InventoryNotFoundException("Product variant was not found"));
        Product parent = variant.getProduct();
        if (parent == null || !parent.isActive() || parent.getArchivedAt() != null || !variant.isActive()) {
            throw new InvalidInventoryOperationException(
                    "Reorder levels can only be changed for active, non-archived product variants"
            );
        }

        InventoryBalance balance = balanceRepository
                .findByLocationAndVariantForUpdate(locationId, variantId)
                .orElseGet(() -> {
                    InventoryBalance created = new InventoryBalance();
                    created.setLocation(location);
                    created.setVariant(variant);
                    created.setOnHandQuantity(0);
                    created.setReservedQuantity(0);
                    return created;
                });

        balance.setReorderLevel(reorderLevel);
        balance.setReorderLevelUpdatedBy(actorUsername.trim());
        balance.setReorderLevelUpdatedAt(java.time.LocalDateTime.now());
        return balanceRepository.saveAndFlush(balance);
    }

    @Transactional(readOnly = true)
    public java.util.List<InventoryBalance> getInventoryBalances(Long locationId) {
        if (locationId == null || locationId <= 0) {
            throw new InvalidInventoryOperationException("A valid inventory location is required");
        }
        InventoryLocation location = locationRepository.findById(locationId)
                .orElseThrow(() -> new InventoryNotFoundException("Inventory location was not found"));
        if (!location.isActive()) {
            throw new InvalidInventoryOperationException("Inventory location is inactive");
        }
        return balanceRepository.findByLocationId(locationId).stream()
                .sorted(java.util.Comparator.comparing(
                        balance -> balance.getVariant().getSku(),
                        java.util.Comparator.nullsLast(String.CASE_INSENSITIVE_ORDER)
                ))
                .toList();
    }

    @Transactional(readOnly = true)
    public java.util.List<nmk_backend.dto.LowStockAlertResponse> getLowStockBalances(Long locationId) {
        if (locationId == null || locationId <= 0) {
            throw new InvalidInventoryOperationException("A valid inventory location is required");
        }
        InventoryLocation location = locationRepository.findById(locationId)
                .orElseThrow(() -> new InventoryNotFoundException("Inventory location was not found"));
        if (!location.isActive()) {
            throw new InvalidInventoryOperationException("Inventory location is inactive");
        }
        return balanceRepository.findByLocationId(locationId).stream()
                .filter(balance -> balance.getVariant().isActive())
                .filter(balance -> balance.getVariant().getProduct() != null)
                .filter(balance -> balance.getVariant().getProduct().isActive())
                .filter(balance -> balance.getVariant().getProduct().getArchivedAt() == null)
                .filter(balance -> balance.getAvailableQuantity() <= 5)
                .sorted(java.util.Comparator.comparing(
                        balance -> balance.getVariant().getSku(),
                        java.util.Comparator.nullsLast(String.CASE_INSENSITIVE_ORDER)
                ))
                .map(nmk_backend.dto.LowStockAlertResponse::from)
                .toList();
    }

    @Transactional(readOnly = true)
    public org.springframework.data.domain.Page<nmk_backend.dto.InventoryMovementResponse> getMovementHistory(
            Long locationId,
            Long variantId,
            String search,
            int page,
            int size
    ) {
        if (locationId == null || locationId <= 0) {
            throw new InvalidInventoryOperationException("A valid inventory location is required");
        }
        if (variantId != null && variantId <= 0) {
            throw new InvalidInventoryOperationException("A valid product variant is required");
        }
        if (page < 0) {
            throw new InvalidInventoryOperationException("Page must be zero or greater");
        }
        if (size < 1 || size > 100) {
            throw new InvalidInventoryOperationException("Page size must be between 1 and 100");
        }
        if (locationRepository.findById(locationId).isEmpty()) {
            throw new InventoryNotFoundException("Inventory location was not found");
        }
        if (variantId != null && variantRepository.findById(variantId).isEmpty()) {
            throw new InventoryNotFoundException("Product variant was not found");
        }

        String normalizedSearch = search == null || search.isBlank() ? null : search.trim().toLowerCase(java.util.Locale.ROOT);
        return movementRepository.findHistory(
                locationId,
                variantId,
                normalizedSearch,
                org.springframework.data.domain.PageRequest.of(page, size)
        ).map(nmk_backend.dto.InventoryMovementResponse::from);
    }

    @Transactional
    public InventoryBalance receivePurchaseOrderStock(
            Long locationId, Long variantId, int quantity,
            String idempotencyKey, Long actorStaffId, String reason,
            Long goodsReceiptId
    ) {
        validateQuantity(quantity);
        if (reason == null || reason.isBlank() || reason.trim().length() > 500) {
            throw new InvalidInventoryOperationException("A purchase receipt reason is required");
        }
        if (goodsReceiptId == null || goodsReceiptId <= 0) {
            throw new InvalidInventoryOperationException("A valid goods receipt reference is required");
        }
        return execute(
                locationId, variantId, quantity, idempotencyKey, actorStaffId,
                reason.trim(), "RECEIPT", quantity, 0, true,
                "GOODS_RECEIPT", goodsReceiptId
        );
    }

    @Transactional
    public InventoryBalance receivePurchaseOrderStockByAdmin(
            Long locationId, Long variantId, int quantity,
            String idempotencyKey, Long actorAdminId, String reason,
            Long goodsReceiptId
    ) {
        return receivePurchaseOrderStockByAdmin(locationId, variantId, quantity,
                idempotencyKey, actorAdminId, reason, goodsReceiptId, null);
    }

    @Transactional
    public InventoryBalance receivePurchaseOrderStockByAdmin(
            Long locationId, Long variantId, int quantity,
            String idempotencyKey, Long actorAdminId, String reason,
            Long goodsReceiptId, BigDecimal unitCost
    ) {
        validateQuantity(quantity);
        validateAdminActor(actorAdminId);
        if (reason == null || reason.isBlank() || reason.trim().length() > 500) {
            throw new InvalidInventoryOperationException("A purchase receipt reason is required");
        }
        if (goodsReceiptId == null || goodsReceiptId <= 0) {
            throw new InvalidInventoryOperationException("A valid goods receipt reference is required");
        }
        validateUnitCost(unitCost);
        return execute(locationId, variantId, quantity, idempotencyKey,
                null, actorAdminId, reason.trim(), "RECEIPT", quantity, 0,
                true, "GOODS_RECEIPT", goodsReceiptId, unitCost);
    }

    @Transactional
    public InventoryBalance returnStockToSupplier(
            Long locationId, Long variantId, int quantity,
            String idempotencyKey, Long actorStaffId, String reason,
            Long supplierReturnId
    ) {
        validateQuantity(quantity);
        if (reason == null || reason.isBlank() || reason.trim().length() > 500) {
            throw new InvalidInventoryOperationException("A supplier return reason is required");
        }
        if (supplierReturnId == null || supplierReturnId <= 0) {
            throw new InvalidInventoryOperationException("A valid supplier return reference is required");
        }
        return execute(
                locationId, variantId, quantity, idempotencyKey, actorStaffId,
                reason.trim(), "SUPPLIER_RETURN", -quantity, 0, false,
                "SUPPLIER_RETURN", supplierReturnId
        );
    }

    @Transactional
    public InventoryBalance returnStockToSupplierByAdmin(
            Long locationId, Long variantId, int quantity,
            String idempotencyKey, Long actorAdminId, String reason,
            Long supplierReturnId
    ) {
        validateQuantity(quantity);
        validateAdminActor(actorAdminId);
        if (reason == null || reason.isBlank() || reason.trim().length() > 500) {
            throw new InvalidInventoryOperationException("A supplier return reason is required");
        }
        if (supplierReturnId == null || supplierReturnId <= 0) {
            throw new InvalidInventoryOperationException("A valid supplier return reference is required");
        }
        return execute(locationId, variantId, quantity, idempotencyKey,
                null, actorAdminId, reason.trim(), "SUPPLIER_RETURN", -quantity, 0,
                false, "SUPPLIER_RETURN", supplierReturnId);
    }

    @Transactional
    public InventoryBalance applyStockCountVariance(
            Long locationId, Long variantId, int quantityDelta,
            String idempotencyKey, Long actorStaffId, String reason,
            Long stockCountSessionId
    ) {
        if (quantityDelta == 0) {
            throw new InvalidInventoryOperationException("A zero stock count variance does not create a movement");
        }
        if (reason == null || reason.isBlank() || reason.trim().length() > 500) {
            throw new InvalidInventoryOperationException("A stock count variance reason is required");
        }
        if (stockCountSessionId == null || stockCountSessionId <= 0) {
            throw new InvalidInventoryOperationException("A valid stock count session reference is required");
        }
        return execute(
                locationId, variantId, Math.abs(quantityDelta), idempotencyKey,
                actorStaffId, reason.trim(), "COUNT_VARIANCE", quantityDelta, 0,
                quantityDelta > 0, "STOCK_COUNT", stockCountSessionId
        );
    }

    @Transactional
    public InventoryBalance applyStockCountVarianceByAdmin(
            Long locationId, Long variantId, int quantityDelta,
            String idempotencyKey, Long actorAdminId, String reason,
            Long stockCountSessionId
    ) {
        validateAdminActor(actorAdminId);
        if (quantityDelta == 0) {
            throw new InvalidInventoryOperationException("A zero stock count variance does not create a movement");
        }
        if (reason == null || reason.isBlank() || reason.trim().length() > 500) {
            throw new InvalidInventoryOperationException("A stock count variance reason is required");
        }
        if (stockCountSessionId == null || stockCountSessionId <= 0) {
            throw new InvalidInventoryOperationException("A valid stock count session reference is required");
        }
        return execute(locationId, variantId, Math.abs(quantityDelta), idempotencyKey,
                null, actorAdminId, reason.trim(), "COUNT_VARIANCE", quantityDelta, 0,
                quantityDelta > 0, "STOCK_COUNT", stockCountSessionId);
    }

    @Transactional
    public InventoryBalance restockCustomerReturn(
            Long locationId, Long variantId, int quantity,
            String idempotencyKey, Long actorStaffId, String reason,
            Long returnId
    ) {
        validateQuantity(quantity);
        if (reason == null || reason.isBlank() || reason.trim().length() > 500) {
            throw new InvalidInventoryOperationException(
                    "A customer return restock reason of 1 to 500 characters is required"
            );
        }
        if (returnId == null || returnId <= 0) {
            throw new InvalidInventoryOperationException("A valid return reference is required");
        }
        return execute(
                locationId, variantId, quantity, idempotencyKey, actorStaffId,
                reason.trim(), "CUSTOMER_RETURN_RESTOCK", quantity, 0, false,
                "POS_RETURN", returnId
        );
    }

    @Transactional
    public InventoryBalance restockCustomerReturnByAdmin(
            Long locationId, Long variantId, int quantity,
            String idempotencyKey, Long actorAdminId, String reason,
            Long returnId
    ) {
        validateQuantity(quantity);
        validateAdminActor(actorAdminId);
        if (reason == null || reason.isBlank() || reason.trim().length() > 500) {
            throw new InvalidInventoryOperationException(
                    "A customer return restock reason of 1 to 500 characters is required");
        }
        if (returnId == null || returnId <= 0) {
            throw new InvalidInventoryOperationException("A valid return reference is required");
        }
        return execute(locationId, variantId, quantity, idempotencyKey,
                null, actorAdminId, reason.trim(), "CUSTOMER_RETURN_RESTOCK", quantity, 0,
                false, "POS_RETURN", returnId);
    }

    @Transactional
    public InventoryBalance adjustStock(
            Long locationId, Long variantId, int quantityDelta,
            String idempotencyKey, Long actorStaffId, String reason
    ) {
        if (quantityDelta == 0) {
            throw new InvalidInventoryOperationException(
                    "Stock adjustment must change the quantity"
            );
        }
        if (reason == null || reason.isBlank() || reason.trim().length() > 500) {
            throw new InvalidInventoryOperationException(
                    "A stock adjustment reason of 1 to 500 characters is required"
            );
        }
        return execute(
                locationId, variantId, 1, idempotencyKey, actorStaffId,
                reason.trim(), "ADJUSTMENT", quantityDelta, 0, false,
                null, null
        );
    }

    @Transactional
    public InventoryBalance adjustStockByAdmin(
            Long locationId, Long variantId, int quantityDelta,
            String idempotencyKey, Long actorAdminId, String reason
    ) {
        return adjustStockByAdmin(locationId, variantId, quantityDelta, idempotencyKey,
                actorAdminId, reason, null);
    }

    @Transactional
    public InventoryBalance adjustStockByAdmin(
            Long locationId, Long variantId, int quantityDelta,
            String idempotencyKey, Long actorAdminId, String reason, BigDecimal unitCost
    ) {
        if (actorAdminId == null || actorAdminId <= 0) {
            throw new InvalidInventoryOperationException("A valid admin identity is required");
        }
        if (quantityDelta == 0) {
            throw new InvalidInventoryOperationException(
                    "Stock adjustment must change the quantity"
            );
        }
        if (reason == null || reason.isBlank() || reason.trim().length() > 500) {
            throw new InvalidInventoryOperationException(
                    "A stock adjustment reason of 1 to 500 characters is required"
            );
        }
        if (quantityDelta > 0) {
            validateUnitCost(unitCost);
        } else if (unitCost != null) {
            throw new InvalidInventoryOperationException(
                    "Purchase unit cost can only be supplied when adding stock"
            );
        }
        return execute(
                locationId, variantId, 1, idempotencyKey,
                null, actorAdminId, reason.trim(), "ADJUSTMENT",
                quantityDelta, 0, false, null, null, unitCost
        );
    }


    /**
     * Archives a product and writes off its unreserved stock through the stock ledger.
     * Existing reservations remain on hand so already-created orders can still be
     * fulfilled or safely released after the product leaves the active catalogue.
     */
    @Transactional
    public Map<String, Object> removeProductFromInventory(
            Long productId, String idempotencyKey, Long actorAdminId, String reason
    ) {
        validateAdminActor(actorAdminId);
        if (productId == null || productId <= 0) {
            throw new InvalidInventoryOperationException("A valid product ID is required");
        }
        if (reason == null || reason.isBlank() || reason.trim().length() > 450) {
            throw new InvalidInventoryOperationException("An archive reason of 1 to 450 characters is required");
        }
        String normalizedKey = validateAndNormalizeIdempotencyKey(idempotencyKey);
        if (normalizedKey.length() > 90) {
            throw new InvalidInventoryOperationException("Archive idempotency key must not exceed 90 characters");
        }

        // Keep the global lock order stable: locations -> product -> variants -> balances.
        List<InventoryLocation> locations = locationRepository.findAll().stream()
                .sorted(Comparator.comparing(InventoryLocation::getId))
                .map(location -> locationRepository.findByIdForUpdate(location.getId())
                        .orElseThrow(() -> new InventoryNotFoundException("Inventory location not found")))
                .toList();

        locations.stream().filter(InventoryLocation::isStockCountLocked).findFirst()
                .ifPresent(location -> {
                    throw new InventoryConflictException(
                            "Cannot archive a product while a physical stock count is active at " + location.getName());
                });

        Product product = productRepository.findByIdForUpdate(productId)
                .orElseThrow(() -> new InventoryNotFoundException("Product not found"));
        if (product.getArchivedAt() != null) {
            throw new InventoryConflictException("Product is already archived");
        }

        List<ProductVariant> variants = variantRepository.findByProductId(productId).stream()
                .sorted(Comparator.comparing(ProductVariant::getId))
                .map(variant -> variantRepository.findByIdForUpdate(variant.getId())
                        .orElseThrow(() -> new InventoryNotFoundException("Product variant not found")))
                .toList();

        int archivedOnHand = 0;
        int archivedAvailable = 0;
        int preservedReserved = 0;
        int stockMovementsCreated = 0;
        LinkedHashSet<Long> affectedLocations = new LinkedHashSet<>();

        for (ProductVariant variant : variants) {
            List<InventoryBalance> snapshots = balanceRepository.findByVariantId(variant.getId()).stream()
                    .sorted(Comparator.comparing(balance -> balance.getLocation().getId()))
                    .toList();

            for (InventoryBalance snapshot : snapshots) {
                InventoryLocation location = locations.stream()
                        .filter(candidate -> candidate.getId().equals(snapshot.getLocation().getId()))
                        .findFirst()
                        .orElseThrow(() -> new InventoryConflictException(
                                "A product stock balance references an unknown inventory location"));

                InventoryBalance balance = balanceRepository
                        .findByLocationAndVariantForUpdate(location.getId(), variant.getId())
                        .orElseThrow(() -> new InventoryConflictException("Inventory balance changed during archive"));

                int available = balance.getAvailableQuantity();
                archivedOnHand = Math.addExact(archivedOnHand, balance.getOnHandQuantity());
                preservedReserved = Math.addExact(preservedReserved, balance.getReservedQuantity());
                if (balance.getOnHandQuantity() > 0 || balance.getReservedQuantity() > 0) {
                    affectedLocations.add(location.getId());
                }

                if (available > 0) {
                    String movementKey = normalizedKey + ":loc:" + location.getId() + ":var:" + variant.getId();
                    execute(
                            location.getId(), variant.getId(), available, movementKey,
                            null, actorAdminId, "Product archived: " + reason.trim(),
                            "ARCHIVE", -available, 0, false,
                            "PRODUCT_ARCHIVE", productId
                    );
                    archivedAvailable = Math.addExact(archivedAvailable, available);
                    stockMovementsCreated++;
                }
            }
        }

        product.setActive(false);
        product.setArchivedAt(LocalDateTime.now());
        product.setArchiveReason(reason.trim());
        // This records the available quantity removed; reserved units stay attached
        // to existing orders and remain in on-hand until consumed or released.
        product.setArchivedStockQuantity(archivedAvailable);
        productRepository.saveAndFlush(product);

        return Map.of(
                "productId", productId,
                "archivedOnHandQuantity", archivedOnHand,
                "archivedAvailableQuantity", archivedAvailable,
                "preservedReservedQuantity", preservedReserved,
                "stockMovementsCreated", stockMovementsCreated,
                "affectedLocationCount", affectedLocations.size(),
                "status", "ARCHIVED"
        );
    }

    @Transactional(readOnly = true)
    public List<Long> getProductInventoryLocationIds(Long productId) {
        if (productId == null || productId <= 0) {
            throw new InvalidInventoryOperationException("A valid product ID is required");
        }
        return variantRepository.findByProductId(productId).stream()
                .flatMap(variant -> balanceRepository.findByVariantId(variant.getId()).stream())
                .filter(balance -> balance.getOnHandQuantity() > 0 || balance.getReservedQuantity() > 0)
                .map(balance -> balance.getLocation().getId())
                .distinct()
                .sorted()
                .toList();
    }

    private InventoryBalance execute(
            Long locationId,
            Long variantId,
            int quantity,
            String idempotencyKey,
            Long actorStaffId,
            String reason,
            String movementType,
            int quantityDelta,
            int reservedDelta,
            boolean allowBalanceCreation,
            String referenceType,
            Long referenceId
    ) {
        return execute(
                locationId, variantId, quantity, idempotencyKey,
                actorStaffId, null, reason, movementType,
                quantityDelta, reservedDelta, allowBalanceCreation,
                referenceType, referenceId
        );
    }

    private InventoryBalance execute(
            Long locationId,
            Long variantId,
            int quantity,
            String idempotencyKey,
            Long actorStaffId,
            Long actorAdminId,
            String reason,
            String movementType,
            int quantityDelta,
            int reservedDelta,
            boolean allowBalanceCreation,
            String referenceType,
            Long referenceId
    ) {
        return execute(locationId, variantId, quantity, idempotencyKey, actorStaffId,
                actorAdminId, reason, movementType, quantityDelta, reservedDelta,
                allowBalanceCreation, referenceType, referenceId, null);
    }

    private InventoryBalance execute(
            Long locationId,
            Long variantId,
            int quantity,
            String idempotencyKey,
            Long actorStaffId,
            Long actorAdminId,
            String reason,
            String movementType,
            int quantityDelta,
            int reservedDelta,
            boolean allowBalanceCreation,
            String referenceType,
            Long referenceId,
            BigDecimal movementUnitCost
    ) {
        if (actorStaffId != null && actorAdminId != null) {
            throw new InvalidInventoryOperationException(
                    "A stock movement cannot have both staff and admin actors"
            );
        }
        validateIds(locationId, variantId);

        String normalizedKey =
                validateAndNormalizeIdempotencyKey(idempotencyKey);

        validateReference(referenceType, referenceId);

        /*
         * Lock order must remain consistent:
         * location -> product -> variant -> balance.
         */
        InventoryLocation location = locationRepository
                .findByIdForUpdate(locationId)
                .orElseThrow(() -> new InventoryNotFoundException(
                        "Inventory location not found"
                ));

        Long productId = variantRepository
                .findProductIdByVariantId(variantId)
                .orElseThrow(() -> new InventoryNotFoundException(
                        "Product variant not found"
                ));

        Product product = productRepository
                .findByIdForUpdate(productId)
                .orElseThrow(() -> new InventoryNotFoundException(
                        "Parent product not found"
                ));

        ProductVariant variant = variantRepository
                .findByIdForUpdate(variantId)
                .orElseThrow(() -> new InventoryNotFoundException(
                        "Product variant not found"
                ));

        if (variant.getProduct() == null
                || !Objects.equals(
                productId,
                variant.getProduct().getId()
        )) {
            throw new InventoryConflictException(
                    "Product variant parent changed during inventory operation"
            );
        }

        /*
         * Idempotency is checked before active-status validation.
         *
         * A completed operation must remain safely retryable even if
         * its location, product, or variant was deactivated afterward.
         *
         * Do not weaken these comparisons. Reusing a key for a different
         * operation or reference must always be rejected.
         */
        var existingMovement =
                movementRepository.findByIdempotencyKey(normalizedKey);

        if (existingMovement.isPresent()) {
            StockMovement existing = existingMovement.get();

            boolean sameOperation =
                    existing.getLocation() != null
                            && Objects.equals(
                            existing.getLocation().getId(),
                            locationId
                    )
                            && existing.getVariant() != null
                            && Objects.equals(
                            existing.getVariant().getId(),
                            variantId
                    )
                            && Objects.equals(
                            existing.getMovementType(),
                            movementType
                    )
                            && Objects.equals(
                            existing.getQuantityDelta(),
                            quantityDelta
                    )
                            && Objects.equals(
                            existing.getReservedDelta(),
                            reservedDelta
                    )
                            && Objects.equals(
                            existing.getReferenceType(),
                            referenceType
                    )
                            && Objects.equals(
                            existing.getReferenceId(),
                            referenceId
                    )
                            && Objects.equals(
                            existing.getActorStaffId(),
                            actorStaffId
                    )
                            && Objects.equals(
                            existing.getActorAdminId(),
                            actorAdminId
                    )
                            && Objects.equals(
                            existing.getReason(),
                            reason
                    )
                            && (movementUnitCost == null || Objects.equals(existing.getUnitCost(),
                                movementUnitCost.setScale(4, RoundingMode.HALF_UP)));

            if (!sameOperation) {
                throw new InventoryConflictException(
                        "Idempotency key was already used for another operation or reference"
                );
            }

            return balanceRepository
                    .findByLocationIdAndVariantId(locationId, variantId)
                    .orElseThrow(() -> new InventoryConflictException(
                            "Previous movement exists but its balance is missing"
                    ));
        }

        if (("RELEASE".equals(movementType) || "CONSUMPTION".equals(movementType))
                && "ORDER".equalsIgnoreCase(referenceType == null ? "" : referenceType)
                && referenceId != null) {
            validateOrderReservationOwnership(locationId, variantId, quantity, referenceId);
        }

        /*
         * New receipts, reservations and sales require active records.
         * Releases, reservation consumption and customer-return restocks remain
         * possible for inactive/archived products so historical transactions can
         * finish. Those products stay out of every active sales catalogue.
         */
        if (location.isStockCountLocked() && !"COUNT_VARIANCE".equals(movementType)) {
            throw new InventoryConflictException(
                    "Inventory is frozen while a physical stock count is in progress"
            );
        }

        boolean requiresActiveLocation =
                "RECEIPT".equals(movementType)
                        || "RESERVATION".equals(movementType)
                        || "SALE".equals(movementType)
                        || "ADJUSTMENT".equals(movementType);
        boolean requiresActiveProduct =
                "RECEIPT".equals(movementType)
                        || "RESERVATION".equals(movementType)
                        || "SALE".equals(movementType)
                        || ("ADJUSTMENT".equals(movementType) && quantityDelta > 0);

        if (requiresActiveLocation && !location.isActive()) {
            throw new InvalidInventoryOperationException("Inventory location is inactive");
        }

        if (requiresActiveProduct) {
            if (!product.isActive() || product.getArchivedAt() != null) {
                throw new InvalidInventoryOperationException(
                        product.getArchivedAt() != null
                                ? "Parent product is archived and cannot receive, reserve, sell or add stock"
                                : "Parent product is inactive"
                );
            }

            if (!variant.isActive()) {
                throw new InvalidInventoryOperationException("Product variant is inactive");
            }
        }

        InventoryBalance balance = balanceRepository
                .findByLocationAndVariantForUpdate(locationId, variantId)
                .orElse(null);

        if (balance == null) {
            if (!allowBalanceCreation) {
                throw new InventoryNotFoundException(
                        "Inventory balance not found. Receive stock first."
                );
            }

            balance = new InventoryBalance();
            balance.setLocation(location);
            balance.setVariant(variant);
            balance.setOnHandQuantity(0);
            balance.setReservedQuantity(0);
            balance.setReorderLevel(0);
        }

        int currentOnHand = balance.getOnHandQuantity();
        int currentReserved = balance.getReservedQuantity();

        if ((quantityDelta == 0 && reservedDelta > 0)
                || "SALE".equals(movementType)) {

            int available = currentOnHand - currentReserved;

            if (available < quantity) {
                throw new InsufficientStockException(
                        "Insufficient available stock. Available: " + available
                );
            }
        }

        if (reservedDelta < 0 && currentReserved < quantity) {
            throw new InsufficientStockException(
                    "Reserved quantity is insufficient. Reserved: "
                            + currentReserved
            );
        }

        int newOnHand;
        int newReserved;

        try {
            newOnHand = Math.addExact(currentOnHand, quantityDelta);
            newReserved = Math.addExact(currentReserved, reservedDelta);
        } catch (ArithmeticException exception) {
            throw new InvalidInventoryOperationException(
                    "Inventory quantity exceeds the supported limit"
            );
        }

        if (newOnHand < 0
                || newReserved < 0
                || newReserved > newOnHand) {
            throw new InvalidInventoryOperationException(
                    "Operation would create an invalid inventory balance"
            );
        }

        BigDecimal valuationUnitCost = null;
        if (quantityDelta > 0 && ("RECEIPT".equals(movementType)
                || "CUSTOMER_RETURN_RESTOCK".equals(movementType)
                || ("ADJUSTMENT".equals(movementType) && movementUnitCost != null))) {
            BigDecimal effectiveUnitCost = movementUnitCost;
            if (effectiveUnitCost == null && balance.getCostInitialized()) {
                effectiveUnitCost = balance.getAverageUnitCost();
            }
            validateUnitCost(effectiveUnitCost);
            if (!balance.getCostInitialized()) {
                if (currentOnHand > 0) {
                    throw new InvalidInventoryOperationException(
                            "Opening inventory cost must be initialized before receiving more stock for this variant"
                    );
                }
                balance.setAverageUnitCost(effectiveUnitCost.setScale(4, RoundingMode.HALF_UP));
                balance.setCostInitialized(true);
            } else {
                BigDecimal oldValue = balance.getAverageUnitCost().multiply(BigDecimal.valueOf(currentOnHand));
                BigDecimal receivedValue = effectiveUnitCost.multiply(BigDecimal.valueOf(quantityDelta));
                BigDecimal newAverage = oldValue.add(receivedValue)
                        .divide(BigDecimal.valueOf(newOnHand), 4, RoundingMode.HALF_UP);
                balance.setAverageUnitCost(newAverage);
            }
            valuationUnitCost = effectiveUnitCost.setScale(4, RoundingMode.HALF_UP);
        } else if (quantityDelta < 0 && ("SALE".equals(movementType) || "ADJUSTMENT".equals(movementType)
                || "SUPPLIER_RETURN".equals(movementType) || "COUNT_VARIANCE".equals(movementType)
                || "CONSUMPTION".equals(movementType))) {
            if (!balance.getCostInitialized() || balance.getAverageUnitCost() == null) {
                throw new InvalidInventoryOperationException(
                        "Inventory cost is not initialized for this location and variant. Reconcile opening cost before removing stock."
                );
            }
            valuationUnitCost = balance.getAverageUnitCost();
        } else if (quantityDelta > 0 && ("ADJUSTMENT".equals(movementType) || "COUNT_VARIANCE".equals(movementType))) {
            if (!balance.getCostInitialized() || balance.getAverageUnitCost() == null) {
                throw new InvalidInventoryOperationException(
                        "Opening inventory cost must be initialized before adding stock through an adjustment"
                );
            }
            valuationUnitCost = balance.getAverageUnitCost();
        }

        balance.setOnHandQuantity(newOnHand);
        balance.setReservedQuantity(newReserved);

        balanceRepository.saveAndFlush(balance);

        StockMovement movement = new StockMovement();
        movement.setLocation(location);
        movement.setVariant(variant);
        movement.setMovementType(movementType);
        movement.setQuantityDelta(quantityDelta);
        movement.setReservedDelta(reservedDelta);
        movement.setOnHandAfter(newOnHand);
        movement.setReservedAfter(newReserved);
        movement.setUnitCost(valuationUnitCost);
        if (valuationUnitCost != null && quantityDelta != 0) {
            movement.setInventoryValueDelta(valuationUnitCost.multiply(BigDecimal.valueOf(quantityDelta))
                    .setScale(2, RoundingMode.HALF_UP));
        }
        movement.setReferenceType(referenceType);
        movement.setReferenceId(referenceId);
        movement.setIdempotencyKey(normalizedKey);
        movement.setActorStaffId(actorStaffId);
        movement.setActorAdminId(actorAdminId);
        movement.setReason(reason);

        movementRepository.saveAndFlush(movement);

        return balance;
    }

    /**
     * A location's reserved total is shared by many online orders. A release or
     * payment conversion must therefore prove that the referenced order owns
     * enough outstanding reservation for this exact location/variant.
     */
    private void validateOrderReservationOwnership(
            Long locationId,
            Long variantId,
            int quantity,
            Long orderId
    ) {
        List<StockMovement> orderMovements =
                movementRepository.findByReferenceTypeAndReferenceIdAndLocationIdAndVariantIdOrderByIdAsc(
                        "ORDER", orderId, locationId, variantId
                );

        int outstandingReservation = 0;
        try {
            for (StockMovement movement : orderMovements) {
                int delta = movement.getReservedDelta() == null ? 0 : movement.getReservedDelta();
                String type = movement.getMovementType();
                if ("RESERVATION".equals(type)) {
                    if (delta <= 0) {
                        throw new InventoryConflictException(
                                "Order reservation history is invalid; manual reconciliation is required"
                        );
                    }
                    outstandingReservation = Math.addExact(outstandingReservation, delta);
                } else if ("RELEASE".equals(type) || "CONSUMPTION".equals(type)) {
                    if (delta >= 0) {
                        throw new InventoryConflictException(
                                "Order reservation history is invalid; manual reconciliation is required"
                        );
                    }
                    outstandingReservation = Math.addExact(outstandingReservation, delta);
                }
            }
        } catch (ArithmeticException exception) {
            throw new InventoryConflictException(
                    "Order reservation history exceeds supported quantities"
            );
        }

        if (outstandingReservation < quantity) {
            throw new InventoryConflictException(
                    "The order does not own enough outstanding reserved stock for this variant. "
                            + "Payment or cancellation requires manual reconciliation."
            );
        }
    }

    private void validateAdminActor(Long actorAdminId) {
        if (actorAdminId == null || actorAdminId <= 0) {
            throw new InvalidInventoryOperationException("A valid admin identity is required");
        }
    }

    private void validateQuantity(int quantity) {
        if (quantity <= 0) {
            throw new InvalidInventoryOperationException(
                    "Quantity must be greater than zero"
            );
        }
    }

    private void validateIds(Long locationId, Long variantId) {
        if (locationId == null || variantId == null
                || locationId <= 0 || variantId <= 0) {
            throw new InvalidInventoryOperationException(
                    "Valid location and variant IDs are required"
            );
        }
    }

    private String validateAndNormalizeIdempotencyKey(String key) {
        if (key == null || key.isBlank() || key.trim().length() > 150) {
            throw new InvalidInventoryOperationException(
                    "A valid idempotency key is required (maximum 150 characters)"
            );
        }

        return key.trim();
    }

    private void validateReference(String referenceType, Long referenceId) {
        if (referenceType != null
                && (referenceType.isBlank()
                || referenceType.trim().length() > 40)) {
            throw new InvalidInventoryOperationException(
                    "Reference type must contain 1 to 40 characters"
            );
        }

        if (referenceId != null && referenceId <= 0) {
            throw new InvalidInventoryOperationException(
                    "Reference ID must be greater than zero"
            );
        }

        if ((referenceType == null) != (referenceId == null)) {
            throw new InvalidInventoryOperationException(
                    "Reference type and reference ID must be supplied together"
            );
        }
    }
}
