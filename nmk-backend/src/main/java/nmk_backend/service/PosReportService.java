package nmk_backend.service;

import nmk_backend.dto.PosSalesReportResponse;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import nmk_backend.dto.PosInventoryReportResponse;
import nmk_backend.entity.*;
import nmk_backend.exception.InventoryNotFoundException;
import nmk_backend.repository.InventoryLocationRepository;
import nmk_backend.repository.InventoryBalanceRepository;
import nmk_backend.repository.PosReturnRepository;
import nmk_backend.repository.PosSaleRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.jdbc.core.JdbcTemplate;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.*;

@Service
public class PosReportService {

    private static final BigDecimal ZERO = new BigDecimal("0.00");
    private static final int REPORT_BATCH_SIZE = 200;
    private static final int INVENTORY_FIRST_PAGE_SIZE = 50;

    private final PosSaleRepository saleRepository;
    private final PosReturnRepository returnRepository;
    private final InventoryLocationRepository locationRepository;
    private final nmk_backend.repository.PosExchangeCreditSettlementRepository exchangeCreditRepository;
    private final InventoryBalanceRepository inventoryBalanceRepository;
    private final AdminLocationAccessService locationAccessService;

    @PersistenceContext
    private EntityManager entityManager;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    public PosReportService(
            PosSaleRepository saleRepository,
            PosReturnRepository returnRepository,
            InventoryLocationRepository locationRepository,
            nmk_backend.repository.PosExchangeCreditSettlementRepository exchangeCreditRepository,
            InventoryBalanceRepository inventoryBalanceRepository
    ) {
        this(saleRepository, returnRepository, locationRepository, exchangeCreditRepository, inventoryBalanceRepository, null);
    }

    @Autowired
    public PosReportService(
            PosSaleRepository saleRepository,
            PosReturnRepository returnRepository,
            InventoryLocationRepository locationRepository,
            nmk_backend.repository.PosExchangeCreditSettlementRepository exchangeCreditRepository,
            InventoryBalanceRepository inventoryBalanceRepository,
            AdminLocationAccessService locationAccessService
    ) {
        this.saleRepository = saleRepository;
        this.returnRepository = returnRepository;
        this.locationRepository = locationRepository;
        this.exchangeCreditRepository = exchangeCreditRepository;
        this.inventoryBalanceRepository = inventoryBalanceRepository;
        this.locationAccessService = locationAccessService;
    }

    @Transactional(readOnly = true)
    public PosInventoryReportResponse getInventoryReport(Long locationId) {
        return getInventoryReport(locationId, null, null);
    }

    @Transactional(readOnly = true)
    public PosInventoryReportResponse getInventoryReport(Long locationId, String username, String role) {
        if (locationId == null || locationId <= 0) {
            throw new IllegalArgumentException("A valid inventory location is required");
        }
        if (locationAccessService != null) locationAccessService.assertCanAccess(username, role, locationId);
        InventoryLocation location = locationRepository.findById(locationId)
                .orElseThrow(() -> new InventoryNotFoundException("Inventory location was not found"));
        Long reportLocationId = location.getId();
        String locationCode = location.getCode();
        String locationName = location.getName();
        List<PosInventoryReportResponse.VariantStock> firstPageRows = new ArrayList<>(INVENTORY_FIRST_PAGE_SIZE);
        long variantCount = 0;
        long onHandQuantity = 0;
        long reservedQuantity = 0;
        long availableQuantity = 0;
        int lowStockCount = 0;
        int pageNumber = 0;
        Page<InventoryBalance> page;
        do {
            page = inventoryBalanceRepository.findByLocationId(
                    locationId,
                    PageRequest.of(pageNumber++, REPORT_BATCH_SIZE, Sort.by(Sort.Direction.ASC, "id"))
            );
            for (InventoryBalance balance : page.getContent()) {
                var row = PosInventoryReportResponse.VariantStock.from(balance);
                variantCount++;
                onHandQuantity += row.onHandQuantity();
                reservedQuantity += row.reservedQuantity();
                availableQuantity += row.availableQuantity();
                if (row.lowStock() && row.availableQuantity() > 0) lowStockCount++;
                if (firstPageRows.size() < INVENTORY_FIRST_PAGE_SIZE) firstPageRows.add(row);
            }
            // Keep only the first display page in memory while accumulating scalar totals.
            entityManager.clear();
        } while (page.hasNext());

        int outOfStockCount = jdbcTemplate.queryForObject("""
                SELECT COUNT(*)
                FROM product_variants v
                JOIN products p ON p.id=v.product_id
                LEFT JOIN inventory_balances b ON b.variant_id=v.id AND b.location_id=?
                WHERE p.active=1 AND p.archived_at IS NULL
                  AND COALESCE(b.on_hand_quantity,0)-COALESCE(b.reserved_quantity,0)<=0
                """, Integer.class, locationId);
        return PosInventoryReportResponse.fromAggregates(
                reportLocationId, locationCode, locationName, variantCount,
                onHandQuantity, reservedQuantity, availableQuantity, lowStockCount,
                outOfStockCount, 0, INVENTORY_FIRST_PAGE_SIZE, variantCount > INVENTORY_FIRST_PAGE_SIZE, firstPageRows
        );
    }

    @Transactional(readOnly = true)
    public Page<PosInventoryReportResponse.VariantStock> getInventoryReportEntries(
            Long locationId, int page, int size, String username, String role
    ) {
        if (locationId == null || locationId <= 0) {
            throw new IllegalArgumentException("A valid inventory location is required");
        }
        if (page < 0 || size < 1 || size > 100) {
            throw new IllegalArgumentException("Page must be non-negative and size must be between 1 and 100");
        }
        if (locationAccessService != null) locationAccessService.assertCanAccess(username, role, locationId);
        locationRepository.findById(locationId)
                .orElseThrow(() -> new InventoryNotFoundException("Inventory location was not found"));

        return inventoryBalanceRepository.findByLocationId(
                        locationId,
                        PageRequest.of(page, size, Sort.by(Sort.Direction.ASC, "id"))
                )
                .map(PosInventoryReportResponse.VariantStock::from);
    }

    @Transactional(readOnly = true)
    public PosSalesReportResponse getSalesReport(Long locationId, LocalDate from, LocalDate to) {
        return getSalesReport(locationId, from, to, null, null);
    }

    @Transactional(readOnly = true)
    public PosSalesReportResponse getSalesReport(Long locationId, LocalDate from, LocalDate to, String username, String role) {
        if (locationId == null || locationId <= 0 || from == null || to == null) {
            throw new IllegalArgumentException("Location, start date and end date are required");
        }
        if (to.isBefore(from)) {
            throw new IllegalArgumentException("End date cannot be before start date");
        }
        if (ChronoUnit.DAYS.between(from, to) > 366) {
            throw new IllegalArgumentException("Report date range cannot exceed 367 calendar days");
        }
        if (locationAccessService != null) locationAccessService.assertCanAccess(username, role, locationId);
        locationRepository.findById(locationId)
                .orElseThrow(() -> new InventoryNotFoundException("Inventory location was not found"));

        var fromDateTime = from.atStartOfDay();
        var toExclusive = to.plusDays(1).atStartOfDay();

        BigDecimal exchangeCreditApplied = Optional.ofNullable(
                exchangeCreditRepository.sumExchangeCreditApplied(locationId, fromDateTime, toExclusive)
        ).orElse(ZERO);

        ReportAccumulator totals = new ReportAccumulator();
        int pageNumber = 0;
        Page<PosSale> salePage;
        do {
            salePage = saleRepository.findCompletedSalesForReport(
                    locationId, fromDateTime, toExclusive,
                    PageRequest.of(pageNumber++, REPORT_BATCH_SIZE, Sort.by(Sort.Direction.ASC, "createdAt", "id"))
            );
            for (PosSale sale : salePage.getContent()) {
                totals.addSale(sale);
            }
            // All sale values and lazy child collections have been consumed by the
            // accumulator; detach this batch before loading the next page.
            entityManager.clear();
        } while (salePage.hasNext());

        pageNumber = 0;
        Page<PosReturn> returnPage;
        do {
            returnPage = returnRepository.findCompletedReturnsForReport(
                    locationId, fromDateTime, toExclusive,
                    PageRequest.of(pageNumber++, REPORT_BATCH_SIZE, Sort.by(Sort.Direction.ASC, "createdAt", "id"))
            );
            for (PosReturn record : returnPage.getContent()) {
                totals.addReturn(record);
            }
            // Return details and refund allocations are consumed before detaching.
            entityManager.clear();
        } while (returnPage.hasNext());

        return totals.toResponse(locationId, from, to, exchangeCreditApplied);
    }

    @Transactional(readOnly = true)
    public Map<String, Object> getSalesAnalyticsExtras(
            Long locationId, LocalDate from, LocalDate to, String username, String role
    ) {
        if (locationId == null || locationId <= 0 || from == null || to == null || to.isBefore(from)) {
            throw new IllegalArgumentException("Location and a valid date range are required");
        }
        if (ChronoUnit.DAYS.between(from, to) > 366) {
            throw new IllegalArgumentException("Sales analytics date range cannot exceed 367 calendar days");
        }
        if (locationAccessService != null) locationAccessService.assertCanAccess(username, role, locationId);
        locationRepository.findById(locationId)
                .orElseThrow(() -> new InventoryNotFoundException("Inventory location was not found"));
        var start = from.atStartOfDay();
        var end = to.plusDays(1).atStartOfDay();

        List<Map<String, Object>> hourly = jdbcTemplate.queryForList("""
                SELECT HOUR(created_at) AS hourOfDay, COUNT(*) AS bills,
                       COALESCE(SUM(grand_total), 0) AS revenue
                FROM pos_sales
                WHERE location_id = ? AND status = 'COMPLETED'
                  AND created_at >= ? AND created_at < ?
                GROUP BY HOUR(created_at)
                ORDER BY hourOfDay
                """, locationId, start, end);
        Map<String, Object> online = jdbcTemplate.queryForMap("""
                SELECT COUNT(*) AS orderCount, COALESCE(SUM(total_amount), 0) AS grossSales
                FROM customer_orders
                WHERE inventory_location_id = ? AND payment_status = 'PAID'
                  AND order_date >= ? AND order_date < ?
                """, locationId, start, end);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("locationId", locationId);
        result.put("from", from);
        result.put("to", to);
        result.put("hourlySales", hourly);
        result.put("onlineOrderCount", ((Number) online.get("orderCount")).longValue());
        result.put("onlineGrossSales", online.get("grossSales"));
        return result;
    }


    @Transactional(readOnly = true)
    public Map<String, Object> getInventoryAnalytics(
            Long locationId, LocalDate from, LocalDate to, String period, String username, String role
    ) {
        if (locationId == null || locationId <= 0 || from == null || to == null || to.isBefore(from)) {
            throw new IllegalArgumentException("Location and a valid date range are required");
        }
        if (ChronoUnit.DAYS.between(from, to) > 366) {
            throw new IllegalArgumentException("Inventory analytics date range cannot exceed 367 calendar days");
        }
        String grouping = "weekly".equalsIgnoreCase(period) ? "weekly" : "daily";
        if (period != null && !period.isBlank()
                && !List.of("daily", "weekly").contains(period.toLowerCase(Locale.ROOT))) {
            throw new IllegalArgumentException("Inventory movement period must be daily or weekly");
        }
        if (locationAccessService != null) locationAccessService.assertCanAccess(username, role, locationId);
        locationRepository.findById(locationId)
                .orElseThrow(() -> new InventoryNotFoundException("Inventory location was not found"));
        var start = from.atStartOfDay();
        var end = to.plusDays(1).atStartOfDay();
        Map<String, Object> stock = jdbcTemplate.queryForMap("""
                SELECT COUNT(*) AS trackedVariants,
                       COUNT(DISTINCT CASE WHEN p.active=1 AND p.archived_at IS NULL THEN p.id END) AS activeProducts,
                       COALESCE(SUM(b.on_hand_quantity),0) AS onHandQuantity,
                       COALESCE(SUM(b.reserved_quantity),0) AS reservedQuantity,
                       COALESCE(SUM(b.on_hand_quantity-b.reserved_quantity),0) AS availableQuantity,
                       COALESCE(SUM(CASE WHEN p.active=1 AND p.archived_at IS NULL
                           AND b.reorder_level>0
                           AND b.on_hand_quantity-b.reserved_quantity>0
                           AND b.on_hand_quantity-b.reserved_quantity<=b.reorder_level
                           THEN 1 ELSE 0 END),0) AS lowStockCount,
                       COALESCE(SUM(CASE WHEN p.active=1 AND p.archived_at IS NULL
                           AND b.on_hand_quantity-b.reserved_quantity<=0 THEN 1 ELSE 0 END),0) AS outOfStockCount,
                       COALESCE(SUM(CASE WHEN b.cost_initialized=1 THEN 1 ELSE 0 END),0) AS costedVariants,
                       COALESCE(SUM(CASE WHEN b.cost_initialized=0 THEN 1 ELSE 0 END),0) AS uncostedVariants,
                       COALESCE(SUM(CASE WHEN b.cost_initialized=1 THEN b.on_hand_quantity*b.average_unit_cost ELSE 0 END),0) AS knownInventoryValue,
                       COALESCE(SUM(b.on_hand_quantity*COALESCE(v.selling_price_override,p.price)),0) AS retailValue
                FROM inventory_balances b
                JOIN product_variants v ON v.id=b.variant_id
                JOIN products p ON p.id=v.product_id
                WHERE b.location_id=?
                """, locationId);
        Map<String, Object> stockStatus = jdbcTemplate.queryForMap("""
                SELECT COALESCE(SUM(CASE WHEN COALESCE(b.on_hand_quantity,0)-COALESCE(b.reserved_quantity,0)>0
                           AND COALESCE(b.reorder_level,0)>0
                           AND COALESCE(b.on_hand_quantity,0)-COALESCE(b.reserved_quantity,0)<=COALESCE(b.reorder_level,0)
                           THEN 1 ELSE 0 END),0) AS lowStockCount,
                       COALESCE(SUM(CASE WHEN COALESCE(b.on_hand_quantity,0)-COALESCE(b.reserved_quantity,0)<=0
                           THEN 1 ELSE 0 END),0) AS outOfStockCount
                FROM product_variants v
                JOIN products p ON p.id=v.product_id
                LEFT JOIN inventory_balances b ON b.variant_id=v.id AND b.location_id=?
                WHERE p.active=1 AND p.archived_at IS NULL
                """, locationId);
        long tracked = ((Number) stock.get("trackedVariants")).longValue();
        long costed = ((Number) stock.get("costedVariants")).longValue();
        long uncosted = ((Number) stock.get("uncostedVariants")).longValue();
        BigDecimal knownValue = new BigDecimal(String.valueOf(stock.get("knownInventoryValue")))
                .setScale(2, java.math.RoundingMode.HALF_UP);
        boolean valuationComplete = uncosted == 0;
        String bucketExpression = "weekly".equals(grouping)
                ? "DATE_SUB(DATE(created_at), INTERVAL WEEKDAY(created_at) DAY)"
                : "DATE(created_at)";
        List<Map<String, Object>> movementTrends = jdbcTemplate.queryForList(
                "SELECT " + bucketExpression + """
                       AS periodStart,
                       COALESCE(SUM(CASE WHEN quantity_delta>0 THEN quantity_delta ELSE 0 END),0) AS stockIn,
                       COALESCE(SUM(CASE WHEN quantity_delta<0 THEN -quantity_delta ELSE 0 END),0) AS stockOut
                FROM stock_movements
                WHERE location_id=? AND created_at>=? AND created_at<?
                  AND quantity_delta<>0
                GROUP BY periodStart
                ORDER BY periodStart
                """, locationId, start, end);
        Map<String, Object> movementTotals = jdbcTemplate.queryForMap("""
                SELECT COALESCE(SUM(CASE WHEN quantity_delta>0 THEN quantity_delta ELSE 0 END),0) AS stockIn,
                       COALESCE(SUM(CASE WHEN quantity_delta<0 THEN -quantity_delta ELSE 0 END),0) AS stockOut,
                       COUNT(*) AS movementCount
                FROM stock_movements
                WHERE location_id=? AND created_at>=? AND created_at<?
                  AND quantity_delta<>0
                """, locationId, start, end);
        List<Map<String, Object>> productVelocity = jdbcTemplate.queryForList("""
                SELECT sold.product_id AS productId, MAX(sold.product_name) AS productName,
                       sold.variant_id AS variantId, MAX(sold.sku) AS sku,
                       COALESCE(SUM(sold.quantity),0) AS unitsSold,
                       COALESCE(SUM(sold.line_value),0) AS salesValue,
                       COALESCE(MAX(b.on_hand_quantity-b.reserved_quantity),0) AS availableQuantity,
                       MAX(CASE WHEN b.cost_initialized=1
                           THEN b.on_hand_quantity*b.average_unit_cost ELSE NULL END) AS stockValue
                FROM (
                    SELECT i.product_id,i.variant_id,i.product_name,i.sku,i.quantity,i.line_total AS line_value
                    FROM pos_sale_items i JOIN pos_sales s ON s.id=i.sale_id
                    WHERE s.location_id=? AND s.status='COMPLETED' AND s.created_at>=? AND s.created_at<?
                    UNION ALL
                    SELECT i.product_id,i.variant_id,i.product_name,i.variant_sku AS sku,
                           i.quantity,(i.quantity*i.price) AS line_value
                    FROM order_items i JOIN customer_orders o ON o.id=i.order_id
                    WHERE o.inventory_location_id=? AND o.payment_status='PAID' AND o.order_date>=? AND o.order_date<?
                      AND i.variant_id IS NOT NULL
                ) sold
                LEFT JOIN inventory_balances b ON b.location_id=? AND b.variant_id=sold.variant_id
                GROUP BY sold.product_id,sold.variant_id
                ORDER BY unitsSold DESC,salesValue DESC
                LIMIT 30
                """, locationId, start, end, locationId, start, end, locationId);
        List<Map<String, Object>> restockWatchlist = jdbcTemplate.queryForList("""
                SELECT p.id AS productId,p.name AS productName,v.id AS variantId,
                       v.sku AS sku,v.variant_name AS variantName,
                       COALESCE(b.on_hand_quantity,0) AS onHandQuantity,
                       COALESCE(b.reserved_quantity,0) AS reservedQuantity,
                       COALESCE(b.on_hand_quantity,0)-COALESCE(b.reserved_quantity,0) AS availableQuantity,
                       COALESCE(b.reorder_level,0) AS reorderLevel,
                       CASE WHEN COALESCE(b.on_hand_quantity,0)-COALESCE(b.reserved_quantity,0)<=0 THEN 'OUT'
                            ELSE 'LOW' END AS stockStatus
                FROM product_variants v
                JOIN products p ON p.id=v.product_id
                LEFT JOIN inventory_balances b ON b.variant_id=v.id AND b.location_id=?
                WHERE p.active=1 AND p.archived_at IS NULL
                  AND (COALESCE(b.on_hand_quantity,0)-COALESCE(b.reserved_quantity,0)<=0
                       OR (COALESCE(b.reorder_level,0)>0
                           AND COALESCE(b.on_hand_quantity,0)-COALESCE(b.reserved_quantity,0)<=COALESCE(b.reorder_level,0)))
                ORDER BY CASE WHEN COALESCE(b.on_hand_quantity,0)-COALESCE(b.reserved_quantity,0)<=0 THEN 0 ELSE 1 END,
                         (COALESCE(b.on_hand_quantity,0)-COALESCE(b.reserved_quantity,0)) ASC,p.name,v.sku
                LIMIT 25
                """, locationId);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("locationId", locationId);
        result.put("from", from);
        result.put("to", to);
        result.put("period", grouping);
        result.put("activeProducts", stock.get("activeProducts"));
        result.put("trackedVariants", tracked);
        result.put("onHandQuantity", stock.get("onHandQuantity"));
        result.put("reservedQuantity", stock.get("reservedQuantity"));
        result.put("availableQuantity", stock.get("availableQuantity"));
        result.put("lowStockCount", stockStatus.get("lowStockCount"));
        result.put("outOfStockCount", stockStatus.get("outOfStockCount"));
        result.put("costedVariants", costed);
        result.put("uncostedVariants", uncosted);
        result.put("costCoveragePercent", tracked == 0 ? 100 : costed * 100.0 / tracked);
        result.put("knownInventoryValue", knownValue);
        result.put("inventoryValuationComplete", valuationComplete);
        result.put("inventoryValue", valuationComplete ? knownValue : null);
        result.put("retailValue", new BigDecimal(String.valueOf(stock.get("retailValue"))).setScale(2, java.math.RoundingMode.HALF_UP));
        result.put("movementTrends", movementTrends);
        result.put("stockIn", movementTotals.get("stockIn"));
        result.put("stockOut", movementTotals.get("stockOut"));
        result.put("netMovement", ((Number) movementTotals.get("stockIn")).longValue()
                - ((Number) movementTotals.get("stockOut")).longValue());
        result.put("movementCount", movementTotals.get("movementCount"));
        result.put("productVelocity", productVelocity);
        result.put("restockWatchlist", restockWatchlist);
        result.put("ageingAvailable", false);
        result.put("ageingNote", "Accurate stock ageing requires lot-level or FIFO quantity tracking. Current balances are variant-level aggregates, so ageing buckets are intentionally not estimated.");
        return result;
    }


    @Transactional(readOnly = true)
    public Map<String, Object> getWastageAnalytics(
            Long locationId, LocalDate from, LocalDate to, String username, String role
    ) {
        validateWastageReportAccess(locationId, from, to, username, role);
        var start = from.atStartOfDay();
        var end = to.plusDays(1).atStartOfDay();
        Map<String, Object> totals = jdbcTemplate.queryForMap("""
                SELECT COUNT(*) AS entryCount,
                       COALESCE(SUM(quantity),0) AS totalQuantity,
                       COALESCE(SUM(CASE WHEN unit_cost_snapshot IS NOT NULL
                           THEN quantity*unit_cost_snapshot ELSE 0 END),0) AS knownLossCost,
                       COALESCE(SUM(CASE WHEN unit_cost_snapshot IS NULL
                           THEN quantity ELSE 0 END),0) AS uncostedQuantity,
                       COALESCE(SUM(CASE WHEN reason_code='DAMAGED' THEN quantity ELSE 0 END),0) AS damagedQuantity,
                       COALESCE(SUM(CASE WHEN reason_code='EXPIRED' THEN quantity ELSE 0 END),0) AS expiredQuantity,
                       COALESCE(SUM(CASE WHEN reason_code='LOST_MISSING' THEN quantity ELSE 0 END),0) AS missingQuantity,
                       COALESCE(SUM(CASE WHEN reason_code='SUPPLIER_DAMAGED' THEN quantity ELSE 0 END),0) AS supplierDamagedQuantity
                FROM pos_wastage_entries
                WHERE location_id=? AND recorded_at>=? AND recorded_at<?
                """, locationId, start, end);
        List<Map<String, Object>> monthlyTrends = jdbcTemplate.queryForList("""
                SELECT DATE_FORMAT(recorded_at,'%Y-%m-01') AS periodStart,
                       COALESCE(SUM(quantity),0) AS quantity,
                       COALESCE(SUM(CASE WHEN unit_cost_snapshot IS NOT NULL
                           THEN quantity*unit_cost_snapshot ELSE 0 END),0) AS knownCost,
                       COALESCE(SUM(CASE WHEN unit_cost_snapshot IS NULL
                           THEN quantity ELSE 0 END),0) AS uncostedQuantity
                FROM pos_wastage_entries
                WHERE location_id=? AND recorded_at>=? AND recorded_at<?
                GROUP BY DATE_FORMAT(recorded_at,'%Y-%m-01')
                ORDER BY periodStart
                """, locationId, start, end);
        List<Map<String, Object>> reasonBreakdown = jdbcTemplate.queryForList("""
                SELECT reason_code AS reasonCode, COUNT(*) AS entryCount,
                       COALESCE(SUM(quantity),0) AS quantity,
                       COALESCE(SUM(CASE WHEN unit_cost_snapshot IS NOT NULL
                           THEN quantity*unit_cost_snapshot ELSE 0 END),0) AS knownCost,
                       COALESCE(SUM(CASE WHEN unit_cost_snapshot IS NULL
                           THEN quantity ELSE 0 END),0) AS uncostedQuantity
                FROM pos_wastage_entries
                WHERE location_id=? AND recorded_at>=? AND recorded_at<?
                GROUP BY reason_code
                ORDER BY quantity DESC, reason_code
                """, locationId, start, end);
        List<Map<String, Object>> entries = jdbcTemplate.queryForList("""
                SELECT w.id, w.product_id AS productId, w.variant_id AS variantId,
                       w.product_name AS productName, w.variant_name AS variantName,
                       w.sku, w.reason_code AS reasonCode, w.reason_detail AS reasonDetail,
                       w.quantity, w.unit_cost_snapshot AS unitCost,
                       CASE WHEN w.unit_cost_snapshot IS NULL THEN NULL
                            ELSE w.quantity*w.unit_cost_snapshot END AS estimatedCost,
                       w.created_by AS recordedBy, w.recorded_at AS recordedAt
                FROM pos_wastage_entries w
                WHERE w.location_id=? AND w.recorded_at>=? AND w.recorded_at<?
                ORDER BY w.recorded_at DESC,w.id DESC
                LIMIT 500
                """, locationId, start, end);
        List<Map<String, Object>> variants = jdbcTemplate.queryForList("""
                SELECT p.id AS productId,p.name AS productName,v.id AS variantId,
                       v.variant_name AS variantName,v.sku,
                       b.on_hand_quantity AS onHandQuantity,
                       b.reserved_quantity AS reservedQuantity,
                       b.on_hand_quantity-b.reserved_quantity AS availableQuantity,
                       CASE WHEN b.cost_initialized=1 THEN b.average_unit_cost ELSE NULL END AS unitCost
                FROM inventory_balances b
                JOIN product_variants v ON v.id=b.variant_id
                JOIN products p ON p.id=v.product_id
                WHERE b.location_id=? AND p.active=1 AND p.archived_at IS NULL
                ORDER BY p.name,v.variant_name,v.sku
                """, locationId);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("locationId", locationId);
        result.put("from", from);
        result.put("to", to);
        result.putAll(totals);
        result.put("monthlyTrends", monthlyTrends);
        result.put("reasonBreakdown", reasonBreakdown);
        result.put("entries", entries);
        result.put("variants", variants);
        result.put("costCoverageComplete", ((Number) totals.get("uncostedQuantity")).longValue() == 0);
        return result;
    }

    @Transactional
    public Map<String, Object> recordWastage(
            Long locationId, Long variantId, Integer quantity, String reasonCode,
            String reasonDetail, String idempotencyKey, String username, String role
    ) {
        if (locationId == null || locationId <= 0 || variantId == null || variantId <= 0
                || quantity == null || quantity <= 0 || quantity > 100000) {
            throw new IllegalArgumentException("Choose a product variant and enter a valid wastage quantity.");
        }
        Set<String> allowedReasons = Set.of("DAMAGED", "EXPIRED", "LOST_MISSING", "SUPPLIER_DAMAGED");
        String normalizedReason = reasonCode == null ? "" : reasonCode.trim().toUpperCase(Locale.ROOT);
        if (!allowedReasons.contains(normalizedReason)) {
            throw new IllegalArgumentException("Choose a valid wastage reason.");
        }
        String key = idempotencyKey == null ? "" : idempotencyKey.trim();
        if (key.isBlank() || key.length() > 140) {
            throw new IllegalArgumentException("A valid operation key is required. Refresh the form and try again.");
        }
        String detail = reasonDetail == null ? "" : reasonDetail.trim();
        if (detail.length() > 500) throw new IllegalArgumentException("Wastage notes cannot exceed 500 characters.");
        if (locationAccessService != null) locationAccessService.assertCanAccess(username, role, locationId);
        locationRepository.findById(locationId)
                .orElseThrow(() -> new InventoryNotFoundException("Inventory location was not found"));

        List<Map<String, Object>> prior = jdbcTemplate.queryForList(
                "SELECT id,quantity,reason_code AS reasonCode FROM pos_wastage_entries WHERE idempotency_key=?",
                key
        );
        if (!prior.isEmpty()) {
            Map<String, Object> replay = new LinkedHashMap<>(prior.get(0));
            replay.put("duplicate", true);
            return replay;
        }

        Map<String, Object> stock;
        try {
            stock = jdbcTemplate.queryForMap("""
                    SELECT b.on_hand_quantity AS onHandQuantity,
                           b.reserved_quantity AS reservedQuantity,
                           CASE WHEN b.cost_initialized=1 THEN 1 ELSE 0 END AS costInitialized,
                           b.average_unit_cost AS averageUnitCost,
                           v.product_id AS productId,v.variant_name AS variantName,
                           v.sku,p.name AS productName
                    FROM inventory_balances b
                    JOIN product_variants v ON v.id=b.variant_id
                    JOIN products p ON p.id=v.product_id
                    WHERE b.location_id=? AND b.variant_id=?
                      AND p.active=1 AND p.archived_at IS NULL
                    FOR UPDATE
                    """, locationId, variantId);
        } catch (org.springframework.dao.EmptyResultDataAccessException exception) {
            throw new IllegalArgumentException("The selected product variant has no active stock record at this location.");
        }
        int onHand = ((Number) stock.get("onHandQuantity")).intValue();
        int reserved = ((Number) stock.get("reservedQuantity")).intValue();
        int available = onHand - reserved;
        if (available < quantity) {
            throw new IllegalArgumentException("Only " + available + " unreserved units are available. Wastage cannot consume reserved stock.");
        }
        int newOnHand = onHand - quantity;
        boolean costInitialized = Boolean.TRUE.equals(stock.get("costInitialized"))
                || "1".equals(String.valueOf(stock.get("costInitialized")));
        BigDecimal unitCost = costInitialized && stock.get("averageUnitCost") != null
                ? new BigDecimal(String.valueOf(stock.get("averageUnitCost"))) : null;
        String productName = String.valueOf(stock.get("productName"));
        String variantName = String.valueOf(stock.get("variantName"));
        String sku = String.valueOf(stock.get("sku"));
        String movementReason = normalizedReason + (detail.isBlank() ? "" : ": " + detail);
        if (movementReason.length() > 500) movementReason = movementReason.substring(0, 500);
        int updated = jdbcTemplate.update("""
                UPDATE inventory_balances
                SET on_hand_quantity=?, version=version+1
                WHERE location_id=? AND variant_id=?
                  AND on_hand_quantity=? AND reserved_quantity=?
                """, newOnHand, locationId, variantId, onHand, reserved);
        if (updated != 1) throw new IllegalArgumentException("Stock changed while recording wastage. Refresh and try again.");

        jdbcTemplate.update("""
                INSERT INTO pos_wastage_entries
                  (location_id,product_id,variant_id,product_name,variant_name,sku,
                   reason_code,reason_detail,quantity,unit_cost_snapshot,idempotency_key,created_by)
                VALUES (?,?,?,?,?,?,?,?,?,?,?,?)
                """, locationId, stock.get("productId"), variantId, productName, variantName, sku,
                normalizedReason, detail.isBlank() ? null : detail, quantity, unitCost, key, username);
        Long wastageId = jdbcTemplate.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
        jdbcTemplate.update("""
                INSERT INTO stock_movements
                  (location_id,variant_id,movement_type,quantity_delta,reserved_delta,
                   on_hand_after,reserved_after,reference_type,reference_id,idempotency_key,reason)
                VALUES (?,?,?,?,?,?,?,?,?,?,?)
                """, locationId, variantId, "WASTAGE", -quantity, 0, newOnHand, reserved,
                "WASTAGE", wastageId, "wastage-" + key, movementReason);
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("id", wastageId);
        response.put("quantity", quantity);
        response.put("reasonCode", normalizedReason);
        response.put("onHandQuantity", newOnHand);
        response.put("availableQuantity", newOnHand - reserved);
        response.put("estimatedCost", unitCost == null ? null : unitCost.multiply(BigDecimal.valueOf(quantity)));
        response.put("duplicate", false);
        return response;
    }

    private void validateWastageReportAccess(
            Long locationId, LocalDate from, LocalDate to, String username, String role
    ) {
        if (locationId == null || locationId <= 0 || from == null || to == null || to.isBefore(from)) {
            throw new IllegalArgumentException("Location and a valid date range are required.");
        }
        if (ChronoUnit.DAYS.between(from, to) > 366) {
            throw new IllegalArgumentException("Wastage report date range cannot exceed 367 calendar days.");
        }
        if (locationAccessService != null) locationAccessService.assertCanAccess(username, role, locationId);
        locationRepository.findById(locationId)
                .orElseThrow(() -> new InventoryNotFoundException("Inventory location was not found"));
    }

    private static long numberAsLong(Object value) {
        return value instanceof Number number ? number.longValue() : 0L;
    }

    @Transactional(readOnly = true)
    public Map<String, Object> getCustomerAnalytics(
            Long locationId, LocalDate from, LocalDate to, String username, String role
    ) {
        if (locationId == null || locationId <= 0 || from == null || to == null || to.isBefore(from)) {
            throw new IllegalArgumentException("Location and a valid date range are required");
        }
        if (ChronoUnit.DAYS.between(from, to) > 366) {
            throw new IllegalArgumentException("Customer analytics date range cannot exceed 367 calendar days");
        }
        if (locationAccessService != null) locationAccessService.assertCanAccess(username, role, locationId);
        locationRepository.findById(locationId)
                .orElseThrow(() -> new InventoryNotFoundException("Inventory location was not found"));

        var start = from.atStartOfDay();
        var end = to.plusDays(1).atStartOfDay();
        String activityCte = """
                WITH activity AS (
                    SELECT COALESCE(
                               NULLIF(TRIM(s.nmk_customer_id), ''),
                               CASE WHEN s.customer_id IS NOT NULL THEN CONCAT('CUSTOMER-', s.customer_id) END,
                               CASE WHEN LENGTH(REGEXP_REPLACE(COALESCE(s.customer_phone, ''), '[^0-9]', '')) >= 10
                                    THEN CONCAT('PHONE-', RIGHT(REGEXP_REPLACE(s.customer_phone, '[^0-9]', ''), 10)) END
                           ) AS customer_key,
                           COALESCE(NULLIF(TRIM(s.customer_name), ''), NULLIF(TRIM(c.name), ''), 'POS customer') AS customer_name,
                           s.customer_id AS customer_id, c.age AS age,
                           s.created_at AS purchased_at, s.grand_total AS amount
                    FROM pos_sales s
                    LEFT JOIN customers c ON c.id = s.customer_id
                    WHERE s.location_id = ? AND s.status = 'COMPLETED'
                    UNION ALL
                    SELECT COALESCE(
                               NULLIF(TRIM(o.nmk_customer_id), ''),
                               CASE WHEN o.customer_id IS NOT NULL THEN CONCAT('CUSTOMER-', o.customer_id) END,
                               CASE WHEN LENGTH(REGEXP_REPLACE(COALESCE(o.phone, ''), '[^0-9]', '')) >= 10
                                    THEN CONCAT('PHONE-', RIGHT(REGEXP_REPLACE(o.phone, '[^0-9]', ''), 10)) END
                           ) AS customer_key,
                           COALESCE(NULLIF(TRIM(c.name), ''), 'Online customer') AS customer_name,
                           o.customer_id AS customer_id, c.age AS age,
                           o.order_date AS purchased_at, o.total_amount AS amount
                    FROM customer_orders o
                    LEFT JOIN customers c ON c.id = o.customer_id
                    WHERE o.inventory_location_id = ? AND o.payment_status = 'PAID'
                ),
                customer_totals AS (
                    SELECT customer_key, MAX(customer_name) AS customer_name, MAX(customer_id) AS customer_id,
                           MAX(age) AS age, COUNT(*) AS lifetime_visits,
                           SUM(amount) AS lifetime_spend, MIN(purchased_at) AS first_purchase,
                           MAX(purchased_at) AS last_purchase,
                           SUM(CASE WHEN purchased_at >= ? AND purchased_at < ? THEN 1 ELSE 0 END) AS period_visits,
                           SUM(CASE WHEN purchased_at >= ? AND purchased_at < ? THEN amount ELSE 0 END) AS period_spend
                    FROM activity
                    WHERE customer_key IS NOT NULL
                    GROUP BY customer_key
                )
                """;
        List<Object> baseArgs = List.of(locationId, locationId, start, end, start, end);

        Map<String, Object> totals = jdbcTemplate.queryForMap(activityCte + """
                SELECT COUNT(*) AS totalCustomers,
                       COALESCE(SUM(CASE WHEN period_visits > 0 THEN 1 ELSE 0 END), 0) AS activeCustomers,
                       COALESCE(SUM(CASE WHEN period_visits > 0 AND first_purchase >= ? THEN 1 ELSE 0 END), 0) AS newCustomers,
                       COALESCE(SUM(CASE WHEN period_visits > 0 AND first_purchase < ? THEN 1 ELSE 0 END), 0) AS repeatCustomers,
                       COALESCE(SUM(period_spend), 0) AS periodSpend,
                       COALESCE(SUM(period_visits), 0) AS periodVisits,
                       COALESCE(AVG(CASE WHEN period_visits > 0 THEN period_spend END), 0) AS averageCustomerSpend,
                       COALESCE(AVG(CASE WHEN period_visits > 0 THEN period_visits END), 0) AS averageVisits
                FROM customer_totals
                """, locationId, locationId, start, end, start, end, start, start);

        List<Map<String, Object>> regularCustomers = jdbcTemplate.queryForList(activityCte + """
                SELECT customer_key AS customerId, customer_name AS customerName,
                       lifetime_visits AS visits, lifetime_spend AS totalSpent,
                       last_purchase AS lastVisit, period_visits AS periodVisits,
                       period_spend AS periodSpend
                FROM customer_totals
                WHERE period_visits > 0
                ORDER BY period_visits DESC, lifetime_spend DESC, last_purchase DESC
                LIMIT 10
                """, baseArgs.toArray());

        List<Map<String, Object>> ageDistribution = jdbcTemplate.queryForList(activityCte + """
                SELECT CASE
                           WHEN age < 18 THEN 'Under 18'
                           WHEN age BETWEEN 18 AND 30 THEN '18 – 30 yrs'
                           WHEN age BETWEEN 31 AND 45 THEN '31 – 45 yrs'
                           WHEN age BETWEEN 46 AND 60 THEN '46 – 60 yrs'
                           ELSE '60+ yrs'
                       END AS ageGroup,
                       COUNT(*) AS customerCount
                FROM customer_totals
                WHERE age IS NOT NULL AND age > 0
                GROUP BY ageGroup
                ORDER BY MIN(age)
                """, baseArgs.toArray());

        List<Map<String, Object>> monthlyTrends = jdbcTemplate.queryForList(activityCte + """
                SELECT DATE_FORMAT(a.purchased_at, '%Y-%m-01') AS month,
                       COUNT(DISTINCT a.customer_key) AS activeCustomers,
                       COUNT(DISTINCT CASE WHEN a.purchased_at > f.first_purchase THEN a.customer_key END) AS repeatCustomers,
                       COALESCE(SUM(a.amount), 0) AS sales,
                       COALESCE(AVG(CASE WHEN f.first_purchase < DATE_FORMAT(a.purchased_at, '%Y-%m-01')
                                         THEN a.amount END), 0) AS repeatAverageSpend,
                       COALESCE(AVG(CASE WHEN f.first_purchase >= DATE_FORMAT(a.purchased_at, '%Y-%m-01')
                                         THEN a.amount END), 0) AS newAverageSpend
                FROM activity a
                JOIN customer_totals f ON f.customer_key = a.customer_key
                WHERE a.purchased_at >= ? AND a.purchased_at < ?
                GROUP BY DATE_FORMAT(a.purchased_at, '%Y-%m-01')
                ORDER BY month
                """, locationId, locationId, start, end, start, end, start, end);

        long active = numberAsLong(totals.get("activeCustomers"));
        long repeat = numberAsLong(totals.get("repeatCustomers"));
        long newCount = numberAsLong(totals.get("newCustomers"));
        long total = numberAsLong(totals.get("totalCustomers"));
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("locationId", locationId);
        result.put("from", from);
        result.put("to", to);
        result.put("totalCustomers", total);
        result.put("activeCustomers", active);
        result.put("newCustomers", newCount);
        result.put("repeatCustomers", repeat);
        result.put("repeatRate", active == 0 ? 0 : repeat * 100.0 / active);
        result.put("newCustomerShare", active == 0 ? 0 : newCount * 100.0 / active);
        result.put("averageCustomerSpend", totals.get("averageCustomerSpend"));
        result.put("averageVisits", totals.get("averageVisits"));
        result.put("averageFirstBill", jdbcTemplate.queryForObject(activityCte + """
                SELECT COALESCE(AVG(first_bill), 0) FROM (
                    SELECT customer_key, MIN(purchased_at) AS first_purchase,
                           SUBSTRING_INDEX(GROUP_CONCAT(amount ORDER BY purchased_at ASC), ',', 1) AS first_bill
                    FROM activity
                    WHERE customer_key IS NOT NULL
                    GROUP BY customer_key
                    HAVING MIN(purchased_at) >= ? AND MIN(purchased_at) < ?
                ) first_purchases
                """, BigDecimal.class, locationId, locationId, start, end, start, end, start, end));
        result.put("ageDistribution", ageDistribution);
        result.put("recordedAgeCustomers", ageDistribution.stream()
                .mapToLong(row -> ((Number) row.get("customerCount")).longValue()).sum());
        result.put("regularCustomers", regularCustomers);
        result.put("monthlyTrends", monthlyTrends);
        result.put("periodVisits", totals.get("periodVisits"));
        result.put("periodSpend", totals.get("periodSpend"));
        return result;
    }

    @Transactional(readOnly = true)
    public Map<String, Object> getCustomerSummary(
            Long locationId, LocalDate from, LocalDate to, String username, String role
    ) {
        if (locationId == null || locationId <= 0 || from == null || to == null || to.isBefore(from)) {
            throw new IllegalArgumentException("Location and a valid date range are required");
        }
        if (ChronoUnit.DAYS.between(from, to) > 366) {
            throw new IllegalArgumentException("Customer summary date range cannot exceed 367 calendar days");
        }
        if (locationAccessService != null) locationAccessService.assertCanAccess(username, role, locationId);
        locationRepository.findById(locationId)
                .orElseThrow(() -> new InventoryNotFoundException("Inventory location was not found"));

        var start = from.atStartOfDay();
        var end = to.plusDays(1).atStartOfDay();
        Map<String, Object> summary = jdbcTemplate.queryForMap("""
                SELECT COUNT(*) AS activeCustomers,
                       COALESCE(SUM(CASE WHEN first_purchase >= ? THEN 1 ELSE 0 END), 0) AS newCustomers,
                       COALESCE(SUM(CASE WHEN first_purchase < ? THEN 1 ELSE 0 END), 0) AS repeatCustomers
                FROM (
                    SELECT customer_key, MIN(purchased_at) AS first_purchase
                    FROM (
                        SELECT COALESCE(
                                   NULLIF(TRIM(s.nmk_customer_id), ''),
                                   CASE WHEN s.customer_id IS NOT NULL THEN CONCAT('CUSTOMER-', s.customer_id) END,
                                   CASE WHEN LENGTH(REGEXP_REPLACE(COALESCE(s.customer_phone, ''), '[^0-9]', '')) >= 10
                                        THEN CONCAT('PHONE-', RIGHT(REGEXP_REPLACE(s.customer_phone, '[^0-9]', ''), 10)) END
                               ) AS customer_key,
                               s.created_at AS purchased_at
                        FROM pos_sales s
                        WHERE s.location_id = ? AND s.status = 'COMPLETED'
                        UNION ALL
                        SELECT COALESCE(
                                   NULLIF(TRIM(o.nmk_customer_id), ''),
                                   CASE WHEN o.customer_id IS NOT NULL THEN CONCAT('CUSTOMER-', o.customer_id) END,
                                   CASE WHEN LENGTH(REGEXP_REPLACE(COALESCE(o.phone, ''), '[^0-9]', '')) >= 10
                                        THEN CONCAT('PHONE-', RIGHT(REGEXP_REPLACE(o.phone, '[^0-9]', ''), 10)) END
                               ) AS customer_key,
                               o.order_date AS purchased_at
                        FROM customer_orders o
                        WHERE o.inventory_location_id = ? AND o.payment_status = 'PAID'
                    ) customer_activity
                    WHERE customer_key IS NOT NULL
                    GROUP BY customer_key
                    HAVING SUM(CASE WHEN purchased_at >= ? AND purchased_at < ? THEN 1 ELSE 0 END) > 0
                ) active_customer_activity
                """, start, start, locationId, locationId, start, end);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("locationId", locationId);
        result.put("from", from);
        result.put("to", to);
        result.put("activeCustomers", ((Number) summary.get("activeCustomers")).longValue());
        result.put("newCustomers", ((Number) summary.get("newCustomers")).longValue());
        result.put("repeatCustomers", ((Number) summary.get("repeatCustomers")).longValue());
        return result;
    }

    @Transactional(readOnly = true)
    public Map<String, Object> getCostingReport(
            Long locationId, LocalDate from, LocalDate to, String username, String role
    ) {
        if (locationId == null || locationId <= 0 || from == null || to == null || to.isBefore(from)) {
            throw new IllegalArgumentException("Location and a valid date range are required");
        }
        if (ChronoUnit.DAYS.between(from, to) > 366) {
            throw new IllegalArgumentException("Costing report date range cannot exceed 367 calendar days");
        }
        if (locationAccessService != null) locationAccessService.assertCanAccess(username, role, locationId);
        locationRepository.findById(locationId)
                .orElseThrow(() -> new InventoryNotFoundException("Inventory location was not found"));
        var start = from.atStartOfDay();
        var end = to.plusDays(1).atStartOfDay();

        Map<String, Object> inventory = jdbcTemplate.queryForMap("""
                SELECT COUNT(*) AS variantCount,
                       COALESCE(SUM(on_hand_quantity),0) AS onHandQuantity,
                       COALESCE(SUM(reserved_quantity),0) AS reservedQuantity,
                       COALESCE(SUM(CASE WHEN cost_initialized=1 THEN 1 ELSE 0 END),0) AS costedVariants,
                       COALESCE(SUM(CASE WHEN on_hand_quantity>0 AND cost_initialized=0 THEN 1 ELSE 0 END),0) AS uncostedVariants,
                       COALESCE(SUM(CASE WHEN cost_initialized=1 THEN on_hand_quantity*average_unit_cost ELSE 0 END),0) AS knownInventoryValue
                FROM inventory_balances WHERE location_id=?
                """, locationId);

        Map<String, Object> sales = jdbcTemplate.queryForMap("""
                SELECT COUNT(*) AS saleLineCount,
                       COALESCE(SUM(quantity*unit_cost_snapshot),0) AS costOfGoodsSold,
                       COALESCE(SUM(CASE WHEN unit_cost_snapshot IS NULL THEN 1 ELSE 0 END),0) AS uncostedSaleLines
                FROM pos_sale_items i JOIN pos_sales s ON s.id=i.sale_id
                WHERE s.location_id=? AND s.status='COMPLETED' AND s.created_at>=? AND s.created_at<?
                """, locationId, start, end);

        Map<String, Object> onlineSales = jdbcTemplate.queryForMap("""
                SELECT COUNT(*) AS onlineSaleLineCount,
                       COALESCE(SUM(quantity*unit_cost_snapshot),0) AS onlineCostOfGoodsSold,
                       COALESCE(SUM(CASE WHEN unit_cost_snapshot IS NULL THEN 1 ELSE 0 END),0) AS uncostedOnlineSaleLines
                FROM order_items i JOIN customer_orders o ON o.id=i.order_id
                WHERE o.inventory_location_id=? AND o.payment_status='PAID' AND o.order_date>=? AND o.order_date<?
                """, locationId, start, end);

        Map<String, Object> returns = jdbcTemplate.queryForMap("""
                SELECT COALESCE(SUM(CASE WHEN restock_disposition='RESTOCK' THEN quantity*unit_cost_snapshot ELSE 0 END),0) AS returnedStockCost,
                       COALESCE(SUM(CASE WHEN restock_disposition='RESTOCK' AND unit_cost_snapshot IS NULL THEN 1 ELSE 0 END),0) AS uncostedRestockLines,
                       COALESCE(SUM(CASE WHEN restock_disposition='RESTOCK' THEN 1 ELSE 0 END),0) AS restockedReturnLines,
                       COALESCE(SUM(refund_amount),0) AS refunds
                FROM pos_return_items i
                JOIN pos_returns r ON r.id=i.return_id
                JOIN pos_sales s ON s.id=r.sale_id
                WHERE s.location_id=? AND r.created_at>=? AND r.created_at<?
                """, locationId, start, end);

        BigDecimal onlineRefunds = Optional.ofNullable(jdbcTemplate.queryForObject("""
                SELECT COALESCE(SUM(r.amount_paise),0) / 100.0
                FROM order_refunds r JOIN customer_orders o ON o.id=r.order_id
                WHERE o.inventory_location_id=? AND r.status='PROCESSED'
                  AND r.created_at>=? AND r.created_at<?
                """, BigDecimal.class, locationId, start, end)).orElse(ZERO);

        BigDecimal knownInventoryValue = new BigDecimal(String.valueOf(inventory.get("knownInventoryValue")));
        BigDecimal cogs = new BigDecimal(String.valueOf(sales.get("costOfGoodsSold")))
                .add(new BigDecimal(String.valueOf(onlineSales.get("onlineCostOfGoodsSold"))));
        BigDecimal returnedCost = new BigDecimal(String.valueOf(returns.get("returnedStockCost")));
        BigDecimal netCogs = cogs.subtract(returnedCost).setScale(2, java.math.RoundingMode.HALF_UP);
        BigDecimal posNetSales = Optional.ofNullable(jdbcTemplate.queryForObject("""
                SELECT COALESCE(SUM(grand_total),0) FROM pos_sales
                WHERE location_id=? AND status='COMPLETED' AND created_at>=? AND created_at<?
                """, BigDecimal.class, locationId, start, end)).orElse(ZERO);
        BigDecimal onlineNetSales = Optional.ofNullable(jdbcTemplate.queryForObject("""
                SELECT COALESCE(SUM(total_amount),0) FROM customer_orders
                WHERE inventory_location_id=? AND payment_status='PAID' AND order_date>=? AND order_date<?
                """, BigDecimal.class, locationId, start, end)).orElse(ZERO);
        BigDecimal netSales = posNetSales.add(onlineNetSales);
        BigDecimal refunds = new BigDecimal(String.valueOf(returns.get("refunds"))).add(onlineRefunds);
        long uncostedInventory = ((Number) inventory.get("uncostedVariants")).longValue();
        long uncostedSales = ((Number) sales.get("uncostedSaleLines")).longValue()
                + ((Number) onlineSales.get("uncostedOnlineSaleLines")).longValue();
        long uncostedReturns = ((Number) returns.get("uncostedRestockLines")).longValue();
        boolean inventoryComplete = uncostedInventory == 0;
        boolean profitabilityComplete = uncostedSales == 0 && uncostedReturns == 0;
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("locationId", locationId);
        result.put("from", from);
        result.put("to", to);
        result.put("variantCount", inventory.get("variantCount"));
        result.put("onHandQuantity", inventory.get("onHandQuantity"));
        result.put("reservedQuantity", inventory.get("reservedQuantity"));
        result.put("costedVariants", inventory.get("costedVariants"));
        result.put("uncostedVariants", uncostedInventory);
        result.put("knownInventoryValue", knownInventoryValue.setScale(2, java.math.RoundingMode.HALF_UP));
        result.put("inventoryValuationComplete", inventoryComplete);
        result.put("inventoryValue", inventoryComplete ? knownInventoryValue.setScale(2, java.math.RoundingMode.HALF_UP) : null);
        result.put("saleLines", ((Number) sales.get("saleLineCount")).longValue()
                + ((Number) onlineSales.get("onlineSaleLineCount")).longValue());
        result.put("onlineSaleLines", onlineSales.get("onlineSaleLineCount"));
        result.put("onlineSales", onlineNetSales.setScale(2, java.math.RoundingMode.HALF_UP));
        result.put("uncostedSaleLines", uncostedSales);
        result.put("costOfGoodsSold", cogs.setScale(2, java.math.RoundingMode.HALF_UP));
        result.put("posCostOfGoodsSold", new BigDecimal(String.valueOf(sales.get("costOfGoodsSold"))).setScale(2, java.math.RoundingMode.HALF_UP));
        result.put("onlineCostOfGoodsSold", new BigDecimal(String.valueOf(onlineSales.get("onlineCostOfGoodsSold"))).setScale(2, java.math.RoundingMode.HALF_UP));
        result.put("restockedReturnLines", returns.get("restockedReturnLines"));
        result.put("uncostedRestockLines", uncostedReturns);
        result.put("returnedStockCost", returnedCost.setScale(2, java.math.RoundingMode.HALF_UP));
        result.put("netCostOfGoodsSold", netCogs);
        result.put("netSales", netSales.subtract(refunds).setScale(2, java.math.RoundingMode.HALF_UP));
        result.put("refunds", refunds.setScale(2, java.math.RoundingMode.HALF_UP));
        result.put("onlineRefunds", onlineRefunds.setScale(2, java.math.RoundingMode.HALF_UP));
        result.put("grossProfit", profitabilityComplete
                ? netSales.subtract(refunds).subtract(netCogs).setScale(2, java.math.RoundingMode.HALF_UP)
                : null);
        result.put("profitabilityComplete", profitabilityComplete);
        return result;
    }


    @Transactional(readOnly = true)
    public Map<String, Object> getFinancialReports(
            Long locationId, LocalDate from, LocalDate to, String username, String role
    ) {
        if (locationId == null || locationId <= 0 || from == null || to == null || to.isBefore(from)) {
            throw new IllegalArgumentException("Location and a valid date range are required.");
        }
        if (ChronoUnit.DAYS.between(from, to) > 366) {
            throw new IllegalArgumentException("Financial report date range cannot exceed 367 calendar days.");
        }
        if (locationAccessService != null) locationAccessService.assertCanAccess(username, role, locationId);
        locationRepository.findById(locationId)
                .orElseThrow(() -> new InventoryNotFoundException("Inventory location was not found"));
        var start = from.atStartOfDay();
        var end = to.plusDays(1).atStartOfDay();

        Map<String, Object> sales = jdbcTemplate.queryForMap("""
                SELECT
                  COALESCE((SELECT SUM(subtotal) FROM pos_sales
                    WHERE location_id=? AND status='COMPLETED' AND created_at>=? AND created_at<?),0)
                  + COALESCE((SELECT SUM(order_totals.gross_amount) FROM (
                      SELECT i.order_id,SUM(i.quantity*i.price) AS gross_amount
                      FROM order_items i JOIN customer_orders o ON o.id=i.order_id
                      WHERE o.inventory_location_id=? AND o.payment_status='PAID' AND o.order_date>=? AND o.order_date<?
                      GROUP BY i.order_id
                    ) order_totals),0) AS grossSales,
                  COALESCE((SELECT SUM(discount_amount) FROM pos_sales
                    WHERE location_id=? AND status='COMPLETED' AND created_at>=? AND created_at<?),0)
                  + GREATEST(0,
                    COALESCE((SELECT SUM(order_totals.gross_amount) FROM (
                      SELECT i.order_id,SUM(i.quantity*i.price) AS gross_amount
                      FROM order_items i JOIN customer_orders o ON o.id=i.order_id
                      WHERE o.inventory_location_id=? AND o.payment_status='PAID' AND o.order_date>=? AND o.order_date<?
                      GROUP BY i.order_id
                    ) order_totals),0)
                    - COALESCE((SELECT SUM(total_amount) FROM customer_orders
                      WHERE inventory_location_id=? AND payment_status='PAID' AND order_date>=? AND order_date<?),0)
                  ) AS discounts
                """,locationId,start,end,locationId,start,end,locationId,start,end,
                locationId,start,end,locationId,start,end);
        Map<String, Object> returnCost = jdbcTemplate.queryForMap("""
                SELECT
                  (SELECT COALESCE(SUM(i.quantity*i.unit_cost_snapshot),0)
                   FROM pos_return_items i JOIN pos_returns r ON r.id=i.return_id
                   JOIN pos_sales s ON s.id=r.sale_id
                   WHERE s.location_id=? AND r.status='COMPLETED' AND r.created_at>=? AND r.created_at<?
                     AND i.restock_disposition='RESTOCK') AS returnedStockCost,
                  (SELECT COUNT(*) FROM pos_return_items i JOIN pos_returns r ON r.id=i.return_id
                   JOIN pos_sales s ON s.id=r.sale_id
                   WHERE s.location_id=? AND r.status='COMPLETED' AND r.created_at>=? AND r.created_at<?
                     AND i.restock_disposition='RESTOCK' AND i.unit_cost_snapshot IS NULL) AS uncostedRestockLines,
                  (SELECT COALESCE(SUM(r.refund_total),0) FROM pos_returns r
                   JOIN pos_sales s ON s.id=r.sale_id
                   WHERE s.location_id=? AND r.status='COMPLETED'
                     AND r.created_at>=? AND r.created_at<?) AS posRefunds
                """,locationId,start,end,locationId,start,end,locationId,start,end);
        BigDecimal onlineRefunds = Optional.ofNullable(jdbcTemplate.queryForObject("""
                SELECT COALESCE(SUM(amount_paise),0)/100.0 FROM order_refunds r
                JOIN customer_orders o ON o.id=r.order_id
                WHERE o.inventory_location_id=? AND r.status='PROCESSED' AND r.created_at>=? AND r.created_at<?
                """,BigDecimal.class,locationId,start,end)).orElse(ZERO);
        Map<String,Object> cost = jdbcTemplate.queryForMap("""
                SELECT
                  (SELECT COALESCE(SUM(quantity*unit_cost_snapshot),0) FROM pos_sale_items i
                   JOIN pos_sales s ON s.id=i.sale_id
                   WHERE s.location_id=? AND s.status='COMPLETED' AND s.created_at>=? AND s.created_at<?) +
                  (SELECT COALESCE(SUM(quantity*unit_cost_snapshot),0) FROM order_items i
                   JOIN customer_orders o ON o.id=i.order_id
                   WHERE o.inventory_location_id=? AND o.payment_status='PAID' AND o.order_date>=? AND o.order_date<?) AS grossCogs,
                  (SELECT COUNT(*) FROM pos_sale_items i JOIN pos_sales s ON s.id=i.sale_id
                   WHERE s.location_id=? AND s.status='COMPLETED' AND s.created_at>=? AND s.created_at<? AND i.unit_cost_snapshot IS NULL) +
                  (SELECT COUNT(*) FROM order_items i JOIN customer_orders o ON o.id=i.order_id
                   WHERE o.inventory_location_id=? AND o.payment_status='PAID' AND o.order_date>=? AND o.order_date<? AND i.unit_cost_snapshot IS NULL) AS uncostedSaleLines
                """,locationId,start,end,locationId,start,end,locationId,start,end,locationId,start,end);
        Map<String,Object> inventory = jdbcTemplate.queryForMap("""
                SELECT COUNT(*) AS trackedVariants,
                       COALESCE(SUM(CASE WHEN cost_initialized=1 THEN 1 ELSE 0 END),0) AS costedVariants,
                       COALESCE(SUM(CASE WHEN cost_initialized=0 AND on_hand_quantity>0 THEN 1 ELSE 0 END),0) AS uncostedVariants,
                       COALESCE(SUM(CASE WHEN cost_initialized=1 THEN on_hand_quantity*average_unit_cost ELSE 0 END),0) AS knownInventoryValue
                FROM inventory_balances WHERE location_id=?
                """,locationId);
        Map<String,Object> expenseTotals = jdbcTemplate.queryForMap("""
                SELECT COUNT(*) AS expenseCount,COALESCE(SUM(amount),0) AS totalExpenses
                FROM pos_operating_expenses
                WHERE location_id=? AND expense_date>=? AND expense_date<?
                """,locationId,from,to.plusDays(1));
        List<Map<String,Object>> expenseBreakdown = jdbcTemplate.queryForList("""
                SELECT category,COUNT(*) AS entryCount,SUM(amount) AS amount
                FROM pos_operating_expenses
                WHERE location_id=? AND expense_date>=? AND expense_date<?
                GROUP BY category ORDER BY amount DESC,category
                """,locationId,from,to.plusDays(1));
        List<Map<String,Object>> expenseEntries = jdbcTemplate.queryForList("""
                SELECT id,expense_number AS voucher,item_name AS item,category,
                       payment_mode AS paymentMode,amount,expense_date AS expenseDate,
                       notes,created_by AS recordedBy,recorded_at AS recordedAt
                FROM pos_operating_expenses
                WHERE location_id=? AND expense_date>=? AND expense_date<?
                ORDER BY expense_date DESC,id DESC LIMIT 500
                """,locationId,from,to.plusDays(1));
        Map<String,Object> supplierPurchaseTotals = jdbcTemplate.queryForMap("""
                SELECT COUNT(*) AS billCount, COALESCE(SUM(b.amount),0) AS purchaseAmount
                FROM supplier_bills b
                LEFT JOIN purchase_orders po ON po.id=b.purchase_order_id
                WHERE COALESCE(b.location_id,po.location_id)=?
                  AND b.status='POSTED' AND b.invoice_date>=? AND b.invoice_date<?
                """,locationId,from,to.plusDays(1));
        Map<String,Object> supplierPaymentTotals = jdbcTemplate.queryForMap("""
                SELECT COUNT(*) AS paymentCount, COALESCE(SUM(p.amount),0) AS paidAmount
                FROM supplier_payments p
                JOIN supplier_bills b ON b.id=p.supplier_bill_id
                LEFT JOIN purchase_orders po ON po.id=b.purchase_order_id
                WHERE COALESCE(b.location_id,po.location_id)=?
                  AND p.status='CONFIRMED' AND b.status='POSTED'
                  AND p.paid_at>=? AND p.paid_at<?
                """,locationId,start,end);
        BigDecimal supplierOutstanding = Optional.ofNullable(jdbcTemplate.queryForObject("""
                SELECT COALESCE(SUM(GREATEST(b.amount-COALESCE(pay.paid,0)-COALESCE(credit.credited,0),0)),0)
                FROM supplier_bills b
                LEFT JOIN purchase_orders po ON po.id=b.purchase_order_id
                LEFT JOIN (
                    SELECT supplier_bill_id,SUM(amount) AS paid
                    FROM supplier_payments
                    WHERE status='CONFIRMED' AND paid_at<?
                    GROUP BY supplier_bill_id
                ) pay ON pay.supplier_bill_id=b.id
                LEFT JOIN (
                    SELECT supplier_bill_id,SUM(amount) AS credited
                    FROM supplier_bill_credit_notes
                    WHERE status='CONFIRMED' AND issue_date<? AND created_at<?
                    GROUP BY supplier_bill_id
                ) credit ON credit.supplier_bill_id=b.id
                WHERE COALESCE(b.location_id,po.location_id)=?
                  AND b.status='POSTED' AND b.invoice_date<? AND b.created_at<?
                """,BigDecimal.class,end,end,end,locationId,end,end)).orElse(ZERO);
        List<Map<String,Object>> supplierBills = jdbcTemplate.queryForList("""
                SELECT b.id,b.invoice_number AS invoiceNumber,b.invoice_date AS invoiceDate,
                       b.due_date AS dueDate,b.amount,b.bill_type AS billType,
                       b.bill_type_label AS billTypeLabel,s.name AS supplierName,
                       COALESCE(pay.paid,0) AS paidToDate,
                       GREATEST(b.amount-COALESCE(pay.paid,0)-COALESCE(credit.credited,0),0) AS outstandingAsOfEnd
                FROM supplier_bills b
                JOIN suppliers s ON s.id=b.supplier_id
                LEFT JOIN purchase_orders po ON po.id=b.purchase_order_id
                LEFT JOIN (
                    SELECT supplier_bill_id,SUM(amount) AS paid
                    FROM supplier_payments
                    WHERE status='CONFIRMED' AND paid_at<?
                    GROUP BY supplier_bill_id
                ) pay ON pay.supplier_bill_id=b.id
                LEFT JOIN (
                    SELECT supplier_bill_id,SUM(amount) AS credited
                    FROM supplier_bill_credit_notes
                    WHERE status='CONFIRMED' AND issue_date<? AND created_at<?
                    GROUP BY supplier_bill_id
                ) credit ON credit.supplier_bill_id=b.id
                WHERE COALESCE(b.location_id,po.location_id)=?
                  AND b.status='POSTED' AND b.invoice_date>=? AND b.invoice_date<? AND b.created_at<?
                ORDER BY b.invoice_date DESC,b.id DESC LIMIT 500
                """,end,end,end,locationId,from,to.plusDays(1),end);
        List<Map<String,Object>> supplierPaymentEntries = jdbcTemplate.queryForList("""
                SELECT p.id,s.name AS supplierName,b.invoice_number AS invoiceNumber,
                       p.payment_method AS paymentMethod,p.reference,p.amount,
                       p.paid_at AS paidAt,p.created_by_username AS recordedBy
                FROM supplier_payments p
                JOIN supplier_bills b ON b.id=p.supplier_bill_id
                JOIN suppliers s ON s.id=p.supplier_id
                LEFT JOIN purchase_orders po ON po.id=b.purchase_order_id
                WHERE COALESCE(b.location_id,po.location_id)=?
                  AND p.status='CONFIRMED' AND b.status='POSTED'
                  AND p.paid_at>=? AND p.paid_at<?
                ORDER BY p.paid_at DESC,p.id DESC LIMIT 500
                """,locationId,start,end);
        List<Map<String,Object>> monthlyRows = jdbcTemplate.queryForList("""
                SELECT month_start AS periodStart,
                       SUM(gross_sales) AS grossSales,SUM(discounts) AS discounts,
                       SUM(refunds) AS refunds,SUM(gross_cogs) AS grossCogs,
                       SUM(uncosted_lines) AS uncostedSaleLines,SUM(expenses) AS expenses,
                       SUM(returned_cost) AS returnedStockCost,
                       SUM(uncosted_return_lines) AS uncostedRestockLines
                FROM (
                  SELECT DATE_FORMAT(s.created_at,'%Y-%m-01') AS month_start,
                         SUM(s.subtotal) AS gross_sales,SUM(s.discount_amount) AS discounts,
                         0 AS refunds,0 AS gross_cogs,0 AS uncosted_lines,0 AS expenses,0 AS returned_cost,0 AS uncosted_return_lines
                  FROM pos_sales s WHERE s.location_id=? AND s.status='COMPLETED' AND s.created_at>=? AND s.created_at<?
                  GROUP BY DATE_FORMAT(s.created_at,'%Y-%m-01')
                  UNION ALL
                  SELECT DATE_FORMAT(o.order_date,'%Y-%m-01'),
                         SUM(order_totals.gross_amount),
                         GREATEST(0,SUM(order_totals.gross_amount)-SUM(o.total_amount)),
                         0,0,0,0,0,0
                  FROM customer_orders o JOIN (
                    SELECT order_id,SUM(quantity*price) AS gross_amount
                    FROM order_items GROUP BY order_id
                  ) order_totals ON order_totals.order_id=o.id
                  WHERE o.inventory_location_id=? AND o.payment_status='PAID' AND o.order_date>=? AND o.order_date<?
                  GROUP BY DATE_FORMAT(o.order_date,'%Y-%m-01')
                  UNION ALL
                  SELECT DATE_FORMAT(r.created_at,'%Y-%m-01'),0,0,SUM(r.refund_total),0,0,0,0,0
                  FROM pos_returns r JOIN pos_sales s ON s.id=r.sale_id
                  WHERE s.location_id=? AND r.status='COMPLETED' AND r.created_at>=? AND r.created_at<?
                  GROUP BY DATE_FORMAT(r.created_at,'%Y-%m-01')
                  UNION ALL
                  SELECT DATE_FORMAT(r.created_at,'%Y-%m-01'),0,0,SUM(r.amount_paise)/100.0,0,0,0,0,0
                  FROM order_refunds r JOIN customer_orders o ON o.id=r.order_id
                  WHERE o.inventory_location_id=? AND r.status='PROCESSED' AND r.created_at>=? AND r.created_at<?
                  GROUP BY DATE_FORMAT(r.created_at,'%Y-%m-01')
                  UNION ALL
                  SELECT DATE_FORMAT(s.created_at,'%Y-%m-01'),0,0,0,
                         COALESCE(SUM(i.quantity*i.unit_cost_snapshot),0),SUM(CASE WHEN i.unit_cost_snapshot IS NULL THEN 1 ELSE 0 END),0,0,0
                  FROM pos_sale_items i JOIN pos_sales s ON s.id=i.sale_id
                  WHERE s.location_id=? AND s.status='COMPLETED' AND s.created_at>=? AND s.created_at<?
                  GROUP BY DATE_FORMAT(s.created_at,'%Y-%m-01')
                  UNION ALL
                  SELECT DATE_FORMAT(o.order_date,'%Y-%m-01'),0,0,0,
                         COALESCE(SUM(i.quantity*i.unit_cost_snapshot),0),SUM(CASE WHEN i.unit_cost_snapshot IS NULL THEN 1 ELSE 0 END),0,0,0
                  FROM order_items i JOIN customer_orders o ON o.id=i.order_id
                  WHERE o.inventory_location_id=? AND o.payment_status='PAID' AND o.order_date>=? AND o.order_date<?
                  GROUP BY DATE_FORMAT(o.order_date,'%Y-%m-01')
                  UNION ALL
                  SELECT DATE_FORMAT(r.created_at,'%Y-%m-01'),0,0,0,0,0,0,
                         COALESCE(SUM(i.quantity*i.unit_cost_snapshot),0),
                         SUM(CASE WHEN i.unit_cost_snapshot IS NULL THEN 1 ELSE 0 END)
                  FROM pos_return_items i JOIN pos_returns r ON r.id=i.return_id
                  JOIN pos_sales s ON s.id=r.sale_id
                  WHERE s.location_id=? AND r.status='COMPLETED' AND r.created_at>=? AND r.created_at<?
                    AND i.restock_disposition='RESTOCK'
                  GROUP BY DATE_FORMAT(r.created_at,'%Y-%m-01')
                  UNION ALL
                  SELECT DATE_FORMAT(e.expense_date,'%Y-%m-01'),0,0,0,0,0,SUM(e.amount),0,0
                  FROM pos_operating_expenses e WHERE e.location_id=? AND e.expense_date>=? AND e.expense_date<?
                  GROUP BY DATE_FORMAT(e.expense_date,'%Y-%m-01')
                ) monthly
                GROUP BY month_start ORDER BY month_start
                """,locationId,start,end,locationId,start,end,locationId,start,end,locationId,start,end,
                locationId,start,end,locationId,start,end,locationId,start,end,locationId,from,to.plusDays(1));
        BigDecimal grossSales=new BigDecimal(String.valueOf(sales.get("grossSales")));
        BigDecimal discounts=new BigDecimal(String.valueOf(sales.get("discounts")));
        BigDecimal refunds=new BigDecimal(String.valueOf(returnCost.get("posRefunds"))).add(onlineRefunds);
        BigDecimal netSales=grossSales.subtract(discounts).subtract(refunds);
        BigDecimal grossCogs=new BigDecimal(String.valueOf(cost.get("grossCogs")));
        BigDecimal returnedCost=new BigDecimal(String.valueOf(returnCost.get("returnedStockCost")));
        BigDecimal netCogs=grossCogs.subtract(returnedCost);
        BigDecimal expenses=new BigDecimal(String.valueOf(expenseTotals.get("totalExpenses")));
        long uncostedSaleLines=((Number)cost.get("uncostedSaleLines")).longValue();
        long uncostedRestockLines=((Number)returnCost.get("uncostedRestockLines")).longValue();
        boolean costingComplete=uncostedSaleLines==0 && uncostedRestockLines==0;
        BigDecimal grossProfit=costingComplete?netSales.subtract(netCogs):null;
        BigDecimal operatingProfit=costingComplete?grossProfit.subtract(expenses):null;
        boolean inventoryComplete=((Number)inventory.get("uncostedVariants")).longValue()==0;
        BigDecimal knownInventory=new BigDecimal(String.valueOf(inventory.get("knownInventoryValue")));
        List<Map<String,Object>> trends=new ArrayList<>();
        for(Map<String,Object> row:monthlyRows){
            BigDecimal mGross=new BigDecimal(String.valueOf(row.get("grossSales")));
            BigDecimal mDiscount=new BigDecimal(String.valueOf(row.get("discounts")));
            BigDecimal mRefund=new BigDecimal(String.valueOf(row.get("refunds")));
            BigDecimal mCogs=new BigDecimal(String.valueOf(row.get("grossCogs"))).subtract(new BigDecimal(String.valueOf(row.get("returnedStockCost"))));
            BigDecimal mExpense=new BigDecimal(String.valueOf(row.get("expenses")));
            boolean mCostingComplete=((Number)row.get("uncostedSaleLines")).longValue()==0 && ((Number)row.get("uncostedRestockLines")).longValue()==0;
            Map<String,Object> point=new LinkedHashMap<>();
            point.put("periodStart",row.get("periodStart"));
            point.put("netSales",mGross.subtract(mDiscount).subtract(mRefund));
            point.put("grossProfit",mCostingComplete?mGross.subtract(mDiscount).subtract(mRefund).subtract(mCogs):null);
            point.put("operatingExpenses",mExpense);
            point.put("netOperatingProfit",mCostingComplete?mGross.subtract(mDiscount).subtract(mRefund).subtract(mCogs).subtract(mExpense):null);
            trends.add(point);
        }
        Map<String,Object> result=new LinkedHashMap<>();
        result.put("locationId",locationId);result.put("from",from);result.put("to",to);
        result.put("grossSales",grossSales);result.put("discounts",discounts);result.put("refunds",refunds);
        result.put("netSales",netSales);result.put("grossCogs",grossCogs);result.put("returnedStockCost",returnedCost);
        result.put("netCogs",netCogs);result.put("grossProfit",grossProfit);result.put("operatingExpenses",expenses);
        result.put("expenseCount",expenseTotals.get("expenseCount"));result.put("netOperatingProfit",operatingProfit);
        result.put("profitabilityComplete",costingComplete);result.put("uncostedSaleLines",uncostedSaleLines);
        result.put("uncostedRestockLines",uncostedRestockLines);
        result.put("inventoryValue",inventoryComplete?knownInventory.setScale(2,java.math.RoundingMode.HALF_UP):null);
        result.put("knownInventoryValue",knownInventory);result.put("inventoryValuationComplete",inventoryComplete);
        result.put("uncostedInventoryVariants",inventory.get("uncostedVariants"));
        result.put("monthlyTrends",trends);result.put("expenseBreakdown",expenseBreakdown);
        result.put("expenseEntries",expenseEntries);
        result.put("supplierPurchaseAmount",supplierPurchaseTotals.get("purchaseAmount"));
        result.put("supplierBillCount",supplierPurchaseTotals.get("billCount"));
        result.put("supplierPaymentsMade",supplierPaymentTotals.get("paidAmount"));
        result.put("supplierPaymentCount",supplierPaymentTotals.get("paymentCount"));
        result.put("supplierOutstandingPayable",supplierOutstanding);
        result.put("supplierBills",supplierBills);
        result.put("supplierPaymentEntries",supplierPaymentEntries);
        return result;
    }

    @Transactional
    public Map<String,Object> recordOperatingExpense(
            Long locationId,String item,String category,String paymentMode,BigDecimal amount,
            LocalDate expenseDate,String notes,String idempotencyKey,String username,String role
    ){
        if(locationId==null||locationId<=0||item==null||item.isBlank()||item.trim().length()>180
                ||category==null||paymentMode==null||amount==null||amount.signum()<=0
                ||amount.scale()>2||amount.compareTo(new BigDecimal("999999999.99"))>0||expenseDate==null){
            throw new IllegalArgumentException("Enter a valid expense item, category, payment mode, amount and date.");
        }
        Set<String> categories=Set.of("FIXED_PAYROLL","FIXED_RENT","UTILITIES","OPERATIONS","MAINTENANCE","OTHER");
        Set<String> modes=Set.of("CASH","UPI","CARD","BANK_TRANSFER","CHEQUE");
        String cat=category.trim().toUpperCase(Locale.ROOT),mode=paymentMode.trim().toUpperCase(Locale.ROOT);
        if(!categories.contains(cat)||!modes.contains(mode))throw new IllegalArgumentException("Choose a supported expense category and payment mode.");
        if(expenseDate.isAfter(LocalDate.now(java.time.ZoneId.of("Asia/Kolkata"))))throw new IllegalArgumentException("Expense date cannot be in the future.");
        if(notes!=null&&notes.length()>500)throw new IllegalArgumentException("Expense notes cannot exceed 500 characters.");
        String operationKey=idempotencyKey==null?"":idempotencyKey.trim();
        if(operationKey.isBlank()||operationKey.length()>150)throw new IllegalArgumentException("A valid expense operation key is required.");
        if(locationAccessService!=null)locationAccessService.assertCanAccess(username,role,locationId);
        locationRepository.findById(locationId).orElseThrow(()->new InventoryNotFoundException("Inventory location was not found"));
        List<Map<String,Object>> previous=jdbcTemplate.queryForList(
                "SELECT location_id AS locationId,expense_number AS voucher,amount,category,item_name AS item,payment_mode AS paymentMode,expense_date AS expenseDate,COALESCE(notes,'') AS notes FROM pos_operating_expenses WHERE idempotency_key=?",
                operationKey
        );
        if(!previous.isEmpty()){
            Map<String,Object> existing=previous.get(0);
            if(((Number)existing.get("locationId")).longValue()!=locationId
                    ||new BigDecimal(String.valueOf(existing.get("amount"))).compareTo(amount)!=0
                    ||!cat.equals(String.valueOf(existing.get("category")))
                    ||!item.trim().equals(String.valueOf(existing.get("item")))
                    ||!mode.equals(String.valueOf(existing.get("paymentMode")))
                    ||!expenseDate.toString().equals(String.valueOf(existing.get("expenseDate")))
                    ||!(notes==null?"":notes.trim()).equals(String.valueOf(existing.get("notes")))){
                throw new IllegalArgumentException("This expense operation key was already used for a different entry.");
            }
            Map<String,Object> replay=new LinkedHashMap<>(existing);
            replay.put("duplicate",true);
            return replay;
        }
        String voucher="EXP-"+UUID.randomUUID().toString().replace("-","").substring(0,12).toUpperCase(Locale.ROOT);
        jdbcTemplate.update("""
                INSERT INTO pos_operating_expenses
                  (expense_number,location_id,item_name,category,payment_mode,amount,expense_date,notes,created_by,idempotency_key)
                VALUES (?,?,?,?,?,?,?,?,?,?)
                """,voucher,locationId,item.trim(),cat,mode,amount,expenseDate,notes==null||notes.isBlank()?null:notes.trim(),username,operationKey);
        Map<String,Object> response=new LinkedHashMap<>();
        response.put("voucher",voucher);response.put("amount",amount);
        response.put("category",cat);response.put("expenseDate",expenseDate);response.put("duplicate",false);
        return response;
    }

    private static class ReportAccumulator {
        private int transactionCount;
        private BigDecimal subtotal = ZERO;
        private BigDecimal discounts = ZERO;
        private BigDecimal netSales = ZERO;
        private BigDecimal refundTotal = ZERO;
        private BigDecimal salesReversals = ZERO;
        private BigDecimal recordedRefundPaymentTotal = ZERO;
        private int customerReturnCount;
        private final Map<String, BigDecimal> salesByPayment = new TreeMap<>();
        private final Map<String, BigDecimal> refundsByPayment = new TreeMap<>();
        private final Map<String, MutableCashier> cashiers = new TreeMap<>();
        private final Map<LocalDate, MutableDaily> daily = new TreeMap<>();
        private final Map<Long, MutableProduct> products = new HashMap<>();

        private void addSale(PosSale sale) {
            transactionCount++;
            subtotal = subtotal.add(sale.getSubtotal());
            discounts = discounts.add(sale.getDiscountAmount());
            netSales = netSales.add(sale.getGrandTotal());

            MutableCashier cashier = cashiers.computeIfAbsent(
                    sale.getCashierUsername(), ignored -> new MutableCashier()
            );
            cashier.transactionCount++;
            cashier.subtotal = cashier.subtotal.add(sale.getSubtotal());
            cashier.discounts = cashier.discounts.add(sale.getDiscountAmount());
            cashier.netSales = cashier.netSales.add(sale.getGrandTotal());

            MutableDaily day = daily.computeIfAbsent(
                    sale.getCreatedAt().toLocalDate(), ignored -> new MutableDaily()
            );
            day.transactionCount++;
            day.netSales = day.netSales.add(sale.getGrandTotal());

            for (PosPayment payment : sale.getPayments()) {
                salesByPayment.merge(payment.getPaymentMethod(), payment.getAmount(), BigDecimal::add);
            }
            for (PosSaleItem item : sale.getItems()) {
                MutableProduct product = products.computeIfAbsent(
                        item.getProductId(),
                        ignored -> new MutableProduct(item.getProductId(), item.getProductName())
                );
                product.quantitySold += item.getQuantity();
                product.grossLineTotal = product.grossLineTotal.add(item.getLineTotal());
            }
        }

        private void addReturn(PosReturn record) {
            refundTotal = refundTotal.add(record.getRefundTotal());
            if ("VOID".equals(record.getReturnType())) {
                salesReversals = salesReversals.add(record.getRefundTotal());
            }
            MutableDaily day = daily.computeIfAbsent(
                    record.getCreatedAt().toLocalDate(), ignored -> new MutableDaily()
            );
            // A full void is a reversal, not a customer return.
            if ("RETURN".equals(record.getReturnType())) {
                customerReturnCount++;
                day.returnCount++;
            }
            day.refunds = day.refunds.add(record.getRefundTotal());

            for (PosRefundPayment payment : record.getRefundPayments()) {
                refundsByPayment.merge(payment.getPaymentMethod(), payment.getAmount(), BigDecimal::add);
                recordedRefundPaymentTotal = recordedRefundPaymentTotal.add(payment.getAmount());
            }
        }

        private PosSalesReportResponse toResponse(
                Long locationId, LocalDate from, LocalDate to, BigDecimal exchangeCreditApplied
        ) {
            List<PosSalesReportResponse.CashierTotals> cashierRows = cashiers.entrySet().stream()
                    .map(entry -> new PosSalesReportResponse.CashierTotals(
                            entry.getKey(), entry.getValue().transactionCount,
                            entry.getValue().subtotal, entry.getValue().discounts, entry.getValue().netSales
                    ))
                    .sorted(Comparator.comparing(
                            PosSalesReportResponse.CashierTotals::netSales, Comparator.reverseOrder()
                    ))
                    .toList();

            List<PosSalesReportResponse.DailyTotals> dailyRows = daily.entrySet().stream()
                    .map(entry -> new PosSalesReportResponse.DailyTotals(
                            entry.getKey(), entry.getValue().transactionCount, entry.getValue().netSales,
                            entry.getValue().returnCount, entry.getValue().refunds,
                            entry.getValue().netSales.subtract(entry.getValue().refunds)
                    ))
                    .toList();

            List<PosSalesReportResponse.ProductTotals> topProducts = products.values().stream()
                    .map(product -> new PosSalesReportResponse.ProductTotals(
                            product.productId, product.productName, product.quantitySold, product.grossLineTotal
                    ))
                    .sorted(Comparator.comparing(
                            PosSalesReportResponse.ProductTotals::grossLineTotal, Comparator.reverseOrder()
                    ))
                    .limit(10)
                    .toList();

            return new PosSalesReportResponse(
                    locationId, from, to, transactionCount,
                    subtotal, discounts, netSales,
                    customerReturnCount, refundTotal, salesReversals,
                    recordedRefundPaymentTotal, exchangeCreditApplied, netSales.subtract(refundTotal),
                    Collections.unmodifiableMap(salesByPayment),
                    Collections.unmodifiableMap(refundsByPayment),
                    cashierRows, dailyRows, topProducts
            );
        }
    }

    private static class MutableCashier {
        private int transactionCount;
        private BigDecimal subtotal = ZERO;
        private BigDecimal discounts = ZERO;
        private BigDecimal netSales = ZERO;
    }

    private static class MutableDaily {
        private int transactionCount;
        private BigDecimal netSales = ZERO;
        private int returnCount;
        private BigDecimal refunds = ZERO;
    }

    private static class MutableProduct {
        private final Long productId;
        private final String productName;
        private long quantitySold;
        private BigDecimal grossLineTotal = ZERO;

        private MutableProduct(Long productId, String productName) {
            this.productId = productId;
            this.productName = productName;
        }
    }
}