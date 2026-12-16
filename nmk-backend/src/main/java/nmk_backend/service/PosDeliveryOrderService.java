package nmk_backend.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import nmk_backend.dto.PosCashMovementRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.*;

@Service
public class PosDeliveryOrderService {
    private static final BigDecimal ZERO = new BigDecimal("0.00");
    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final AdminLocationAccessService access;
    private final PosShiftService shifts;

    public PosDeliveryOrderService(JdbcTemplate jdbc, ObjectMapper mapper,
            AdminLocationAccessService access, PosShiftService shifts) {
        this.jdbc = jdbc;
        this.mapper = mapper;
        this.access = access;
        this.shifts = shifts;
    }

    @Transactional
    public void createFromSale(Long saleId, String username) {
        Integer trackerTableCount = jdbc.queryForObject("""
            SELECT COUNT(*) FROM information_schema.tables
            WHERE table_schema = DATABASE() AND table_name = 'pos_delivery_orders'
            """, Integer.class);
        if (trackerTableCount == null || trackerTableCount == 0) return;
        Map<String,Object> sale = jdbc.queryForMap("""
            SELECT id, invoice_number, location_id, customer_name, customer_phone,
                   grand_total, balance_due, cashier_username
            FROM pos_sales WHERE id = ?
            """, saleId);
        if (jdbc.queryForList("SELECT id FROM pos_delivery_orders WHERE sale_id = ?", saleId).size() > 0) return;

        List<Map<String,Object>> items = jdbc.queryForList("""
            SELECT si.id, si.product_id AS productId, si.variant_id AS variantId,
                   si.sku, si.product_name AS productName, si.variant_name AS variantName,
                   si.variant_attributes_json AS variantAttributes, si.quantity,
                   si.unit_price AS unitPrice, si.line_total AS lineTotal,
                   si.sale_type AS saleType, si.lens_details_json AS lensDetails,
                   si.prescription_type AS prescriptionType, si.lens_type AS lensType,
                   si.photochromic, si.prescription_json AS prescription,
                   p.category
            FROM pos_sale_items si
            JOIN products p ON p.id = si.product_id
            WHERE si.sale_id = ?
            ORDER BY si.id
            """, saleId);
        List<Map<String,Object>> eligible = items.stream().filter(item -> eligibleCategory(
                Objects.toString(item.get("category"), ""))).toList();
        if (eligible.isEmpty()) return;

        String snapshot;
        String prescription;
        try {
            snapshot = mapper.writeValueAsString(eligible);
            List<Map<String,Object>> prescriptions = eligible.stream()
                    .filter(item -> item.get("prescription") != null)
                    .map(item -> Map.of("saleItemId", item.get("id"), "productName", item.get("productName"),
                            "prescription", item.get("prescription")))
                    .toList();
            prescription = prescriptions.isEmpty() ? null : mapper.writeValueAsString(prescriptions);
        } catch (Exception ex) {
            throw new IllegalStateException("Optical delivery details could not be saved.", ex);
        }
        BigDecimal total = (BigDecimal)sale.get("grand_total");
        BigDecimal due = (BigDecimal)sale.get("balance_due");
        BigDecimal paid = total.subtract(due).max(ZERO);
        jdbc.update("""
            INSERT INTO pos_delivery_orders
              (order_number, sale_id, location_id, customer_name, customer_phone, status,
               item_snapshot_json, prescription_snapshot_json, grand_total, paid_total,
               balance_due, created_by)
            VALUES (?, ?, ?, ?, ?, 'PENDING', ?, ?, ?, ?, ?, ?)
            """, "TMP-" + UUID.randomUUID(), saleId, sale.get("location_id"),
                sale.get("customer_name"), sale.get("customer_phone"), snapshot, prescription,
                total, paid, due, username);
        Long id = jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
        jdbc.update("UPDATE pos_delivery_orders SET order_number = ? WHERE id = ?",
                "NMK-DO-" + String.format(Locale.ROOT, "%06d", id), id);
        jdbc.update("INSERT INTO pos_delivery_order_status_history (delivery_order_id, from_status, to_status, changed_by) VALUES (?, NULL, 'PENDING', ?)", id, username);
    }

    @Transactional(readOnly = true)
    public List<Map<String,Object>> list(Long locationId, String status, String search,
                                          String username, String role) {
        access.assertCanAccess(username, role, locationId);
        String filter = status == null || status.isBlank() ? "ALL" : status.trim().toUpperCase(Locale.ROOT);
        if (!Set.of("ALL", "PENDING", "FOR_DELIVERY", "COMPLETED").contains(filter))
            throw new IllegalArgumentException("Invalid delivery status.");
        String term = search == null ? "" : search.trim();
        return jdbc.queryForList("""
            SELECT d.id, d.order_number AS orderNumber, d.sale_id AS saleId,
                   s.invoice_number AS invoiceNumber, d.location_id AS locationId,
                   d.customer_name AS customerName, d.customer_phone AS customerPhone,
                   d.status, d.grand_total AS grandTotal, d.paid_total AS paidTotal,
                   d.balance_due AS balanceDue, d.created_at AS createdAt,
                   d.updated_at AS updatedAt, d.completed_at AS completedAt,
                   d.item_snapshot_json AS itemsJson, d.prescription_snapshot_json AS prescriptionJson
            FROM pos_delivery_orders d JOIN pos_sales s ON s.id = d.sale_id
            WHERE d.location_id = ? AND (? = 'ALL' OR d.status = ?)
              AND (? = '' OR d.order_number LIKE ? OR s.invoice_number LIKE ?
                   OR d.customer_name LIKE ? OR d.customer_phone LIKE ?)
            ORDER BY d.created_at DESC, d.id DESC LIMIT 500
            """, locationId, filter, filter, term, "%"+term+"%", "%"+term+"%",
                "%"+term+"%", "%"+term+"%");
    }

    @Transactional(readOnly = true)
    public List<Map<String,Object>> customerActivity(Long locationId, String period,
            String search, String username, String role) {
        access.assertCanAccess(username, role, locationId);
        int days = switch (period == null ? "" : period.trim().toLowerCase(Locale.ROOT)) {
            case "week", "7d", "week_ago" -> 7;
            case "month", "30d", "month_ago" -> 30;
            case "6months", "180d", "six_months" -> 180;
            case "1year", "365d", "one_year" -> 365;
            default -> throw new IllegalArgumentException("Choose Week ago, Month ago, 6 months ago or 1 year ago.");
        };
        String term = search == null ? "" : search.trim();
        return jdbc.queryForList("""
            WITH eligible AS (
              SELECT s.id AS saleId, s.nmk_customer_id AS nmkCustomerId,
                     s.customer_name AS customerName, s.customer_phone AS customerPhone,
                     s.invoice_number AS invoiceNumber, s.created_at AS purchasedAt,
                     s.grand_total AS grandTotal, s.balance_due AS balanceDue,
                     GROUP_CONCAT(DISTINCT p.category ORDER BY p.category SEPARATOR ', ') AS category,
                     CASE
                       WHEN NULLIF(TRIM(s.nmk_customer_id), '') IS NOT NULL THEN CONCAT('ID:', s.nmk_customer_id)
                       WHEN LENGTH(REGEXP_REPLACE(COALESCE(s.customer_phone, ''), '[^0-9]', '')) >= 10
                         THEN CONCAT('PHONE:', RIGHT(REGEXP_REPLACE(s.customer_phone, '[^0-9]', ''), 10))
                       ELSE CONCAT('SALE:', s.id)
                     END AS customerKey
              FROM pos_sales s
              JOIN pos_sale_items si ON si.sale_id = s.id
              JOIN products p ON p.id = si.product_id
              WHERE s.location_id = ? AND UPPER(s.status) = 'COMPLETED'
                AND (LOWER(p.category) LIKE '%eyeglass%'
                  OR LOWER(p.category) LIKE '%power sunglasses%'
                  OR LOWER(p.category) LIKE '%optical%lens%')
              GROUP BY s.id, s.nmk_customer_id, s.customer_name, s.customer_phone,
                       s.invoice_number, s.created_at, s.grand_total, s.balance_due
            ), ranked AS (
              SELECT e.*,
                ROW_NUMBER() OVER (PARTITION BY customerKey ORDER BY purchasedAt DESC, saleId DESC) AS rn,
                COUNT(*) OVER (PARTITION BY customerKey) AS prescriptionPurchaseCount,
                SUM(grandTotal) OVER (PARTITION BY customerKey) AS prescriptionSpend
              FROM eligible e
            )
            SELECT customerKey, nmkCustomerId, customerName, customerPhone,
                   saleId AS latestSaleId, invoiceNumber AS latestInvoiceNumber,
                   purchasedAt AS lastPurchaseAt, category AS latestCategory,
                   grandTotal AS latestPurchaseTotal, balanceDue AS latestBalanceDue,
                   prescriptionPurchaseCount, prescriptionSpend
            FROM ranked
            WHERE rn = 1 AND purchasedAt >= DATE_SUB(CURRENT_TIMESTAMP, INTERVAL ? DAY)
              AND (? = '' OR customerName LIKE ? OR customerPhone LIKE ? OR nmkCustomerId LIKE ? OR invoiceNumber LIKE ?)
            ORDER BY purchasedAt DESC, customerName
            LIMIT 500
            """, locationId, days, term, "%"+term+"%", "%"+term+"%", "%"+term+"%", "%"+term+"%");
    }

    @Transactional(readOnly = true)
    public List<Map<String,Object>> customerActivityDetails(Long locationId, String customerKey,
            String username, String role) {
        access.assertCanAccess(username, role, locationId);
        if (customerKey == null || customerKey.isBlank() || customerKey.length() > 80)
            throw new IllegalArgumentException("Invalid customer activity reference.");
        return jdbc.queryForList("""
            SELECT s.id AS saleId, s.invoice_number AS invoiceNumber, s.created_at AS purchasedAt,
                   s.grand_total AS grandTotal, s.balance_due AS balanceDue,
                   s.customer_name AS customerName, s.customer_phone AS customerPhone,
                   si.id AS saleItemId, si.product_name AS productName, si.quantity,
                   si.line_total AS lineTotal, p.category,
                   si.prescription_json AS prescriptionJson, si.lens_details_json AS lensDetailsJson,
                   si.prescription_type AS prescriptionType, si.lens_type AS lensType
            FROM pos_sales s
            JOIN pos_sale_items si ON si.sale_id = s.id
            JOIN products p ON p.id = si.product_id
            WHERE s.location_id = ? AND UPPER(s.status) = 'COMPLETED'
              AND (LOWER(p.category) LIKE '%eyeglass%'
                OR LOWER(p.category) LIKE '%power sunglasses%'
                OR LOWER(p.category) LIKE '%optical%lens%')
              AND CASE
                WHEN NULLIF(TRIM(s.nmk_customer_id), '') IS NOT NULL THEN CONCAT('ID:', s.nmk_customer_id)
                WHEN LENGTH(REGEXP_REPLACE(COALESCE(s.customer_phone, ''), '[^0-9]', '')) >= 10
                  THEN CONCAT('PHONE:', RIGHT(REGEXP_REPLACE(s.customer_phone, '[^0-9]', ''), 10))
                ELSE CONCAT('SALE:', s.id)
              END = ?
            ORDER BY s.created_at DESC, s.id DESC, si.id
            """, locationId, customerKey);
    }

    @Transactional
    public Map<String,Object> updateStatus(Long id, String nextStatus, String username, String role) {
        Map<String,Object> order = jdbc.queryForMap(
                "SELECT * FROM pos_delivery_orders WHERE id = ? FOR UPDATE", id);
        access.assertCanAccess(username, role, ((Number)order.get("location_id")).longValue());
        String current = Objects.toString(order.get("status"), "");
        String next = nextStatus == null ? "" : nextStatus.trim().toUpperCase(Locale.ROOT);
        boolean valid = ("PENDING".equals(current) && "FOR_DELIVERY".equals(next))
                || ("FOR_DELIVERY".equals(current) && "COMPLETED".equals(next));
        if (!valid) throw new IllegalArgumentException("Delivery status can only move Pending → For Delivery → Completed.");
        jdbc.update("""
            UPDATE pos_delivery_orders SET status = ?, updated_by = ?,
              completed_at = CASE WHEN ? = 'COMPLETED' THEN CURRENT_TIMESTAMP ELSE completed_at END,
              version = version + 1 WHERE id = ?
            """, next, username, next, id);
        jdbc.update("INSERT INTO pos_delivery_order_status_history (delivery_order_id, from_status, to_status, changed_by) VALUES (?, ?, ?, ?)", id, current, next, username);
        return jdbc.queryForMap("""
            SELECT id, order_number AS orderNumber, sale_id AS saleId, status,
                   customer_name AS customerName, customer_phone AS customerPhone,
                   grand_total AS grandTotal, paid_total AS paidTotal, balance_due AS balanceDue
            FROM pos_delivery_orders WHERE id = ?
            """, id);
    }

    @Transactional
    public Map<String,Object> recordPayment(Long saleId, Map<String,Object> request,
                                             String username, String role) {
        String key = required(request.get("idempotencyKey"), "Payment idempotency key");
        if (key.length() > 150) throw new IllegalArgumentException("Payment idempotency key is too long.");
        String method = Objects.toString(request.get("paymentMethod"), "").trim().toUpperCase(Locale.ROOT);
        if (!Set.of("CASH","UPI","CARD").contains(method))
            throw new IllegalArgumentException("Payment method must be Cash, UPI or Card.");
        BigDecimal amount = money(request.get("amount"), "Payment amount");
        if (amount.signum() <= 0) throw new IllegalArgumentException("Payment amount must be greater than zero.");
        BigDecimal tendered = request.get("tenderedAmount") == null ? amount
                : money(request.get("tenderedAmount"), "Cash tendered");
        if ("CASH".equals(method) && tendered.compareTo(amount) < 0)
            throw new IllegalArgumentException("Cash tendered cannot be less than the payment amount.");
        String reference = request.get("transactionReference") == null ? null
                : request.get("transactionReference").toString().trim();
        if (reference != null && reference.isEmpty()) reference = null;
        if (reference != null && reference.length() > 150)
            throw new IllegalArgumentException("Payment reference is too long.");

        List<Map<String,Object>> prior = jdbc.queryForList("""
            SELECT sale_id AS saleId, amount, payment_method AS paymentMethod
            FROM pos_sale_payment_idempotency WHERE idempotency_key = ?
            """, key);
        if (!prior.isEmpty()) {
            Map<String,Object> row = prior.get(0);
            if (((Number)row.get("saleId")).longValue() != saleId
                    || ((BigDecimal)row.get("amount")).compareTo(amount) != 0
                    || !method.equals(row.get("paymentMethod")))
                throw new IllegalArgumentException("This payment key was already used with different details.");
            return salePaymentSummary(saleId);
        }

        Map<String,Object> sale = jdbc.queryForMap(
                "SELECT id, location_id AS locationId, shift_id AS shiftId, balance_due AS balanceDue, status FROM pos_sales WHERE id = ? FOR UPDATE", saleId);
        access.assertCanAccess(username, role, ((Number)sale.get("locationId")).longValue());
        BigDecimal due = (BigDecimal)sale.get("balanceDue");
        if (!"COMPLETED".equalsIgnoreCase(Objects.toString(sale.get("status"), "")))
            throw new IllegalArgumentException("Only completed POS sales can receive additional payments.");
        if (amount.compareTo(due) > 0)
            throw new IllegalArgumentException("Payment cannot exceed the remaining balance of " + due + ".");

        Long shiftId = request.get("shiftId") instanceof Number n ? n.longValue() : null;
        if ("CASH".equals(method)) {
            if (shiftId == null) throw new IllegalArgumentException("Select your open POS shift to record a cash payment.");
            shifts.requireOpenShiftForManagerAction(shiftId, ((Number)sale.get("locationId")).longValue(), username, role);
        }
        BigDecimal change = tendered.subtract(amount).max(ZERO);
        jdbc.update("""
            INSERT INTO pos_payments (sale_id, payment_method, amount, tendered_amount, change_amount, transaction_reference)
            VALUES (?, ?, ?, ?, ?, ?)
            """, saleId, method, amount, "CASH".equals(method) ? tendered : null,
                change, reference);
        Long paymentId = jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
        jdbc.update("UPDATE pos_sales SET balance_due = balance_due - ? WHERE id = ?", amount, saleId);
        jdbc.update("""
            INSERT INTO pos_sale_payment_idempotency
              (sale_id, idempotency_key, payment_id, amount, payment_method)
            VALUES (?, ?, ?, ?, ?)
            """, saleId, key, paymentId, amount, method);
        if ("CASH".equals(method)) {
            shifts.recordCashMovement(shiftId, new PosCashMovementRequest(
                    "CASH_IN", amount, "POS-ADDITIONAL-PAYMENT-" + UUID.nameUUIDFromBytes(key.getBytes(java.nio.charset.StandardCharsets.UTF_8)),
                    "Additional payment for POS sale " + saleId), username, role);
        }
        jdbc.update("""
            UPDATE pos_delivery_orders d
            JOIN pos_sales s ON s.id = d.sale_id
            SET d.paid_total = s.grand_total - s.balance_due, d.balance_due = s.balance_due
            WHERE d.sale_id = ?
            """, saleId);
        return salePaymentSummary(saleId);
    }

    private Map<String,Object> salePaymentSummary(Long saleId) {
        Map<String,Object> result = jdbc.queryForMap("""
            SELECT id AS saleId, invoice_number AS invoiceNumber, grand_total AS grandTotal,
                   balance_due AS balanceDue FROM pos_sales WHERE id = ?
            """, saleId);
        result.put("payments", jdbc.queryForList("""
            SELECT id, payment_method AS paymentMethod, amount, tendered_amount AS tenderedAmount,
                   change_amount AS changeAmount, transaction_reference AS transactionReference
            FROM pos_payments WHERE sale_id = ? ORDER BY id
            """, saleId));
        return result;
    }

    private boolean eligibleCategory(String category) {
        String value = category.trim().toLowerCase(Locale.ROOT).replaceAll("[^a-z ]", " ").replaceAll("\\s+", " ");
        return value.contains("eyeglass") || value.contains("power sunglasses")
                || value.equals("optical lens") || value.equals("optical lenses")
                || (value.contains("optical") && value.contains("lens"));
    }

    private BigDecimal money(Object raw, String label) {
        try { return new BigDecimal(Objects.toString(raw, "0")).setScale(2, RoundingMode.HALF_UP); }
        catch (Exception ex) { throw new IllegalArgumentException(label + " is invalid."); }
    }
    private String required(Object raw, String label) {
        if (raw == null || raw.toString().trim().isEmpty()) throw new IllegalArgumentException(label + " is required.");
        return raw.toString().trim();
    }
}
