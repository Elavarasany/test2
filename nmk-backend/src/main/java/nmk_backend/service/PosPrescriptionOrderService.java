package nmk_backend.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import nmk_backend.dto.PosCashMovementRequest;
import nmk_backend.dto.PosCheckoutRequest;
import nmk_backend.dto.PosPaymentRequest;
import nmk_backend.dto.PosSaleResponse;
import nmk_backend.entity.PosShift;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.*;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.nio.charset.StandardCharsets;

@Service
public class PosPrescriptionOrderService {
    private static final BigDecimal ZERO = new BigDecimal("0.00");
    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final AdminLocationAccessService access;
    private final PosShiftService shifts;
    private final PosCheckoutService checkout;

    public PosPrescriptionOrderService(JdbcTemplate jdbc, ObjectMapper mapper,
            AdminLocationAccessService access, PosShiftService shifts, PosCheckoutService checkout) {
        this.jdbc = jdbc;
        this.mapper = mapper;
        this.access = access;
        this.shifts = shifts;
        this.checkout = checkout;
    }

    @Transactional(readOnly = true)
    public List<Map<String,Object>> list(Long locationId, String status, String search, String username, String role) {
        access.assertCanAccess(username, role, locationId);
        String normalized = status == null || status.isBlank() ? "ALL" : status.trim().toUpperCase(Locale.ROOT);
        if (!Set.of("ALL","PENDING","READY_FOR_DELIVERY","DELIVERED","CANCELLED").contains(normalized))
            throw new IllegalArgumentException("Invalid prescription order status filter.");
        String term = search == null ? "" : search.trim();
        return jdbc.queryForList("""
            SELECT id, order_number AS orderNumber, location_id AS locationId, customer_id AS customerId,
                   customer_name AS customerName, customer_phone AS customerPhone, status,
                   expected_delivery_date AS expectedDeliveryDate, subtotal, discount_amount AS discountAmount,
                   grand_total AS grandTotal, advance_total AS advanceTotal, balance_due AS balanceDue,
                   sale_id AS saleId, created_at AS createdAt, updated_at AS updatedAt,
                   delivered_at AS deliveredAt, cancelled_at AS cancelledAt
            FROM pos_prescription_orders
            WHERE location_id = ? AND (? = 'ALL' OR status = ?)
              AND (? = '' OR order_number LIKE ? OR customer_name LIKE ? OR customer_phone LIKE ?)
            ORDER BY created_at DESC, id DESC LIMIT 500
            """, locationId, normalized, normalized, term, "%" + term + "%", "%" + term + "%", "%" + term + "%");
    }

    @Transactional(readOnly = true)
    public Map<String,Object> get(Long id, String username, String role) {
        Map<String,Object> order = jdbc.queryForMap("SELECT * FROM pos_prescription_orders WHERE id = ?", id);
        access.assertCanAccess(username, role, ((Number)order.get("location_id")).longValue());
        List<Map<String,Object>> payments = jdbc.queryForList("""
            SELECT id, payment_type AS paymentType, payment_method AS paymentMethod, amount,
                   tendered_amount AS tenderedAmount, change_amount AS changeAmount,
                   transaction_reference AS transactionReference, shift_id AS shiftId,
                   created_by AS createdBy, created_at AS createdAt
            FROM pos_prescription_order_payments WHERE order_id = ? ORDER BY id
            """, id);
        List<Map<String,Object>> history = jdbc.queryForList("""
            SELECT from_status AS fromStatus, to_status AS toStatus, note, changed_by AS changedBy, created_at AS createdAt
            FROM pos_prescription_order_status_history WHERE order_id = ? ORDER BY id
            """, id);
        order.put("payments", payments);
        order.put("statusHistory", history);
        try {
            order.put("items", mapper.readValue((String)order.get("item_snapshot_json"), new TypeReference<Map<String,Object>>(){}));
            Object prescription = order.get("prescription_snapshot_json");
            order.put("prescription", prescription == null ? null : mapper.readValue((String)prescription, new TypeReference<Map<String,Object>>(){}));
        } catch (Exception ex) {
            throw new IllegalStateException("Stored prescription order details could not be read.", ex);
        }
        return order;
    }

    @Transactional
    public Map<String,Object> create(Map<String,Object> body, String username, String role) {
        PosCheckoutRequest sale = mapper.convertValue(body.get("checkout"), PosCheckoutRequest.class);
        if (sale == null || sale.getLocationId() == null || sale.getShiftId() == null
                || sale.getItems() == null || sale.getItems().isEmpty())
            throw new IllegalArgumentException("Customer, location, shift and at least one order item are required.");
        access.assertCanAccess(username, role, sale.getLocationId());
        String idempotencyKey = requiredText(sale.getIdempotencyKey(), "Order idempotency key");
        if (idempotencyKey.length() > 150) throw new IllegalArgumentException("Order idempotency key is too long.");
        String requestFingerprint = fingerprint(body);
        List<Map<String,Object>> previousOrders = jdbc.queryForList(
                "SELECT id, request_fingerprint FROM pos_prescription_orders WHERE idempotency_key = ?",
                idempotencyKey);
        if (!previousOrders.isEmpty()) {
            Map<String,Object> previous = previousOrders.get(0);
            if (!requestFingerprint.equals(previous.get("request_fingerprint")))
                throw new IllegalArgumentException("This order idempotency key was already used with different details.");
            return get(((Number)previous.get("id")).longValue(), username, role);
        }
        shifts.requireOpenShift(sale.getShiftId(), sale.getLocationId(), username);
        String name = requiredText(sale.getCustomerName(), "Customer name");
        String phone = sale.getCustomerPhone() == null ? "" : sale.getCustomerPhone().replaceAll("[^0-9]", "");
        if (!phone.matches("[6-9][0-9]{9}")) throw new IllegalArgumentException("Enter a valid 10-digit customer mobile number.");
        if (sale.getItems().size() > 50) throw new IllegalArgumentException("An order can contain at most 50 item lines.");
        BigDecimal subtotal = ZERO;
        List<Map<String,Object>> priceSnapshot = new ArrayList<>();
        for (var item : sale.getItems()) {
            if (item == null || item.getProductId() == null || item.getVariantId() == null || item.getQuantity() == null || item.getQuantity() <= 0)
                throw new IllegalArgumentException("Every order item needs a product, variant and positive quantity.");
            checkout.validatePrescriptionOrderItem(item);
            BigDecimal price = jdbc.queryForObject("""
                SELECT COALESCE(v.selling_price_override, p.price)
                FROM products p JOIN product_variants v ON v.product_id = p.id
                WHERE p.id = ? AND v.id = ? AND p.active = 1 AND v.active = 1
                """, BigDecimal.class, item.getProductId(), item.getVariantId());
            priceSnapshot.add(Map.of(
                    "productId", item.getProductId(),
                    "variantId", item.getVariantId(),
                    "unitPrice", price.toPlainString()
            ));
            BigDecimal coatingTotal = ZERO;
            if (item.getCoatings() != null) {
                if (item.getCoatings().size() > 20) throw new IllegalArgumentException("An order item can contain at most 20 coating entries.");
                for (Map<String,Object> coating : item.getCoatings()) {
                    if (coating == null || coating.get("price") == null)
                        throw new IllegalArgumentException("Every coating needs a valid price.");
                    BigDecimal coatingPrice = new BigDecimal(coating.get("price").toString()).setScale(2, RoundingMode.HALF_UP);
                    if (coatingPrice.signum() < 0) throw new IllegalArgumentException("Coating price cannot be negative.");
                    coatingTotal = coatingTotal.add(coatingPrice);
                }
            }
            subtotal = subtotal.add(price.add(coatingTotal).multiply(BigDecimal.valueOf(item.getQuantity())));
        }
        subtotal = subtotal.setScale(2, RoundingMode.HALF_UP);
        BigDecimal discount = sale.getDiscountAmount() == null ? ZERO : sale.getDiscountAmount().setScale(2, RoundingMode.HALF_UP);
        if (discount.signum() < 0 || discount.compareTo(subtotal) > 0) throw new IllegalArgumentException("Order discount is invalid.");
        if (discount.signum() > 0 && "CASHIER".equalsIgnoreCase(role)) throw new IllegalArgumentException("Only managers or administrators may apply an order discount.");
        BigDecimal total = subtotal.subtract(discount).setScale(2, RoundingMode.HALF_UP);
        List<Map<String,Object>> advances = body.get("advancePayments") instanceof List<?> list
                ? (List<Map<String,Object>>) (List<?>) list : List.of();
        BigDecimal advanceTotal = ZERO;
        for (Map<String,Object> payment : advances) advanceTotal = advanceTotal.add(validatePayment(payment));
        advanceTotal = advanceTotal.setScale(2, RoundingMode.HALF_UP);
        if (advanceTotal.compareTo(total) > 0) throw new IllegalArgumentException("Advance payment cannot exceed the order total.");
        String expected = Objects.toString(body.get("expectedDeliveryDate"), "").trim();
        LocalDate expectedDate = expected.isBlank() ? null : LocalDate.parse(expected);
        if (expectedDate != null && expectedDate.isBefore(LocalDate.now())) throw new IllegalArgumentException("Expected delivery date cannot be in the past.");
        Map<String,Object> prescription = body.get("prescription") instanceof Map<?,?> p ? (Map<String,Object>)p : Map.of();
        String itemsJson;
        String prescriptionJson;
        try {
            Map<String,Object> itemSnapshot = new LinkedHashMap<>();
            itemSnapshot.put("checkout", sale);
            itemSnapshot.put("displayItems", body.get("displayItems") instanceof List<?> ? body.get("displayItems") : List.of());
            itemSnapshot.put("priceSnapshot", priceSnapshot);
            itemsJson = mapper.writeValueAsString(itemSnapshot);
            prescriptionJson = prescription.isEmpty() ? null : mapper.writeValueAsString(prescription);
        } catch (Exception ex) { throw new IllegalArgumentException("Order details could not be saved."); }
        jdbc.update("""
            INSERT INTO pos_prescription_orders
            (order_number, idempotency_key, request_fingerprint, location_id, customer_name, customer_phone,
             status, expected_delivery_date, item_snapshot_json, prescription_snapshot_json, subtotal,
             discount_amount, grand_total, advance_total, balance_due, created_by)
            VALUES (?, ?, ?, ?, ?, ?, 'PENDING', ?, ?, ?, ?, ?, ?, 0, ?, ?)
            """, "NEW-" + UUID.randomUUID(), idempotencyKey, requestFingerprint, sale.getLocationId(),
                name, phone, expectedDate, itemsJson, prescriptionJson, subtotal, discount, total, total, username);
        Long id = jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
        String orderNumber = "NMK-PO-" + String.format(Locale.ROOT, "%06d", id);
        jdbc.update("UPDATE pos_prescription_orders SET order_number = ?, advance_total = ?, balance_due = ? WHERE id = ?",
                orderNumber, advanceTotal, total.subtract(advanceTotal), id);
        insertStatus(id, null, "PENDING", "Prescription order created", username);
        for (Map<String,Object> payment : advances) recordPayment(id, "ADVANCE", payment, sale.getShiftId(), username, role);
        return get(id, username, role);
    }

    @Transactional
    public Map<String,Object> addAdvance(Long id, Map<String,Object> payment, Long shiftId, String username, String role) {
        Map<String,Object> order = lockOrder(id, username, role);
        if (paymentAlreadyRecorded(id, "ADVANCE", payment)) return get(id, username, role);
        if (!Set.of("PENDING","READY_FOR_DELIVERY").contains(order.get("status"))) throw new IllegalArgumentException("Payments cannot be added to a completed or cancelled order.");
        Long locationId = ((Number)order.get("location_id")).longValue();
        shifts.requireOpenShift(shiftId, locationId, username);
        BigDecimal amount = validatePayment(payment);
        BigDecimal balance = (BigDecimal)order.get("balance_due");
        if (amount.compareTo(balance) > 0) throw new IllegalArgumentException("Payment exceeds the remaining balance.");
        recordPayment(id, "ADVANCE", payment, shiftId, username, role);
        jdbc.update("UPDATE pos_prescription_orders SET advance_total = advance_total + ?, balance_due = balance_due - ? WHERE id = ?",
                amount, amount, id);
        return get(id, username, role);
    }

    @Transactional
    public Map<String,Object> markReady(Long id, String username, String role) {
        Map<String,Object> order = lockOrder(id, username, role);
        if ("READY_FOR_DELIVERY".equals(order.get("status"))) return get(id, username, role);
        if (!"PENDING".equals(order.get("status"))) throw new IllegalArgumentException("Only pending orders can be marked ready.");
        changeStatus(id, "PENDING", "READY_FOR_DELIVERY", "Product received and ready for collection", username);
        return get(id, username, role);
    }

    @Transactional
    public Map<String,Object> cancel(Long id, String reason, Long shiftId, String username, String role) {
        Map<String,Object> order = lockOrder(id, username, role);
        if ("CANCELLED".equals(order.get("status"))) return get(id, username, role);
        if (!Set.of("PENDING","READY_FOR_DELIVERY").contains(order.get("status"))) throw new IllegalArgumentException("Only undelivered orders can be cancelled.");
        String note = requiredText(reason, "Cancellation reason");
        if (note.length() > 500) throw new IllegalArgumentException("Cancellation reason is too long.");
        Long locationId = ((Number)order.get("location_id")).longValue();
        List<Map<String,Object>> advances = jdbc.queryForList("SELECT payment_method, amount, shift_id, id FROM pos_prescription_order_payments WHERE order_id = ? AND payment_type = 'ADVANCE' ORDER BY id", id);
        BigDecimal refundTotal = ZERO;
        for (Map<String,Object> p : advances) refundTotal = refundTotal.add((BigDecimal)p.get("amount"));
        if (refundTotal.signum() > 0 && shiftId == null) throw new IllegalArgumentException("Select an open shift to process the advance refund.");
        if (refundTotal.signum() > 0) shifts.requireOpenShift(shiftId, locationId, username);
        for (Map<String,Object> p : advances) {
            Map<String,Object> refund = new HashMap<>();
            refund.put("paymentMethod", p.get("payment_method"));
            refund.put("amount", p.get("amount"));
            refund.put("idempotencyKey", "PO-REFUND-" + id + "-" + p.get("id"));
            refund.put("transactionReference", "Order cancellation " + id);
            recordPayment(id, "REFUND", refund, shiftId, username, role);
        }
        jdbc.update("UPDATE pos_prescription_orders SET advance_total = 0, balance_due = grand_total, cancelled_by = ?, cancellation_reason = ?, cancelled_at = CURRENT_TIMESTAMP WHERE id = ?",
                username, note, id);
        changeStatus(id, (String)order.get("status"), "CANCELLED", note, username);
        return get(id, username, role);
    }

    @Transactional
    public PosSaleResponse deliver(Long id, Long shiftId, List<Map<String,Object>> deliveryPayments,
                                   String username, String role) {
        Map<String,Object> order = lockOrder(id, username, role);
        if ("DELIVERED".equals(order.get("status")) && order.get("sale_id") != null)
            return checkout.getSale(((Number)order.get("sale_id")).longValue(), username, role);
        if (!"READY_FOR_DELIVERY".equals(order.get("status"))) throw new IllegalArgumentException("Only ready orders can be delivered.");
        Long locationId = ((Number)order.get("location_id")).longValue();
        shifts.requireOpenShift(shiftId, locationId, username);
        BigDecimal due = (BigDecimal)order.get("balance_due");
        BigDecimal paidNow = ZERO;
        for (Map<String,Object> p : deliveryPayments) paidNow = paidNow.add(validatePayment(p));
        if (paidNow.compareTo(due) != 0) throw new IllegalArgumentException("Collect the exact remaining balance before completing delivery.");
        String snapshot = (String)order.get("item_snapshot_json");
        try {
            Map<String,Object> stored = mapper.readValue(snapshot, new TypeReference<Map<String,Object>>(){});
            PosCheckoutRequest sale = mapper.convertValue(stored.get("checkout"), PosCheckoutRequest.class);
            Map<Long,BigDecimal> agreedPrices = new HashMap<>();
            if (stored.get("priceSnapshot") instanceof List<?> savedPrices) {
                for (Object raw : savedPrices) {
                    if (raw instanceof Map<?,?> priceRow && priceRow.get("variantId") != null && priceRow.get("unitPrice") != null) {
                        agreedPrices.put(Long.valueOf(priceRow.get("variantId").toString()),
                                new BigDecimal(priceRow.get("unitPrice").toString()));
                    }
                }
            }
            if (agreedPrices.size() != sale.getItems().size())
                throw new IllegalStateException("The agreed item price snapshot is incomplete; delivery is blocked for review.");
            sale.setShiftId(shiftId);
            sale.setIdempotencyKey("PRESCRIPTION-ORDER-" + id);
            Map<String,BigDecimal> combined = new TreeMap<>();
            Map<String,String> references = new HashMap<>();
            List<Map<String,Object>> old = jdbc.queryForList("SELECT payment_method, amount, transaction_reference FROM pos_prescription_order_payments WHERE order_id = ? AND payment_type = 'ADVANCE' ORDER BY id", id);
            for (Map<String,Object> p : old) {
                String method = p.get("payment_method").toString();
                combined.merge(method, (BigDecimal)p.get("amount"), BigDecimal::add);
                references.putIfAbsent(method, Objects.toString(p.get("transaction_reference"), null));
            }
            for (Map<String,Object> p : deliveryPayments) {
                String method = Objects.toString(p.get("paymentMethod"), "").toUpperCase(Locale.ROOT);
                combined.merge(method, validatePayment(p), BigDecimal::add);
                references.put(method, Objects.toString(p.get("transactionReference"), references.get(method)));
            }
            if (combined.size() > 3) throw new IllegalArgumentException("The POS invoice supports up to three payment methods. Consolidate payments by method before delivery.");
            List<PosPaymentRequest> payments = new ArrayList<>();
            Map<Integer,BigDecimal> prepaidCashAmounts = new HashMap<>();
            int paymentIndex = 0;
            for (var entry : combined.entrySet()) {
                payments.add(payment(entry.getKey(), entry.getValue(), references.get(entry.getKey())));
                if ("CASH".equals(entry.getKey())) {
                    BigDecimal prepaidCash = old.stream().filter(p -> "CASH".equals(p.get("payment_method")))
                            .map(p -> (BigDecimal)p.get("amount")).reduce(ZERO, BigDecimal::add);
                    if (prepaidCash.signum() > 0) prepaidCashAmounts.put(paymentIndex, prepaidCash);
                }
                paymentIndex++;
            }
            sale.setPayments(payments);
            PosSaleResponse result = checkout.checkout(sale, username, role, prepaidCashAmounts, agreedPrices);
            jdbc.update("UPDATE pos_prescription_orders SET status = 'DELIVERED', sale_id = ?, delivered_by = ?, delivered_at = CURRENT_TIMESTAMP, advance_total = grand_total, balance_due = 0 WHERE id = ?",
                    result.id(), username, id);
            insertStatus(id, "READY_FOR_DELIVERY", "DELIVERED", "Delivered and final POS invoice " + result.invoiceNumber(), username);
            for (Map<String,Object> p : deliveryPayments) recordPayment(id, "DELIVERY", p, shiftId, username, role);
            return result;
        } catch (IllegalArgumentException ex) { throw ex; }
        catch (Exception ex) { throw new IllegalStateException("Prescription order could not be converted into a POS sale.", ex); }
    }

    private String fingerprint(Map<String,Object> body) {
        try {
            byte[] bytes = mapper.writeValueAsBytes(body);
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (Exception ex) {
            throw new IllegalArgumentException("Order request could not be fingerprinted.");
        }
    }

    private Map<String,Object> lockOrder(Long id, String username, String role) {
        Map<String,Object> row = jdbc.queryForMap("SELECT * FROM pos_prescription_orders WHERE id = ? FOR UPDATE", id);
        access.assertCanAccess(username, role, ((Number)row.get("location_id")).longValue());
        return row;
    }

    private boolean paymentAlreadyRecorded(Long orderId, String type, Map<String,Object> p) {
        String method = Objects.toString(p.get("paymentMethod"), "").trim().toUpperCase(Locale.ROOT);
        BigDecimal amount = validatePayment(p);
        String key = requiredText(Objects.toString(p.get("idempotencyKey"), ""), "Payment idempotency key");
        List<Map<String,Object>> existing = jdbc.queryForList(
                "SELECT order_id, payment_type, payment_method, amount FROM pos_prescription_order_payments WHERE idempotency_key = ?",
                key);
        if (existing.isEmpty()) return false;
        Map<String,Object> row = existing.get(0);
        if (((Number)row.get("order_id")).longValue() != orderId
                || !type.equals(row.get("payment_type"))
                || !method.equals(row.get("payment_method"))
                || ((BigDecimal)row.get("amount")).compareTo(amount) != 0) {
            throw new IllegalArgumentException("This payment idempotency key was already used with different payment details.");
        }
        return true;
    }

    private void recordPayment(Long orderId, String type, Map<String,Object> p, Long shiftId, String username, String role) {
        String method = Objects.toString(p.get("paymentMethod"), "").trim().toUpperCase(Locale.ROOT);
        BigDecimal amount = validatePayment(p);
        String key = requiredText(Objects.toString(p.get("idempotencyKey"), ""), "Payment idempotency key");
        if (key.length() > 150) throw new IllegalArgumentException("Payment idempotency key is too long.");
        if (paymentAlreadyRecorded(orderId, type, p)) return;
        BigDecimal tendered = p.get("tenderedAmount") == null ? amount : new BigDecimal(p.get("tenderedAmount").toString());
        BigDecimal change = tendered.subtract(amount).max(ZERO);
        jdbc.update("""
            INSERT INTO pos_prescription_order_payments
            (order_id, payment_type, payment_method, amount, tendered_amount, change_amount,
             transaction_reference, idempotency_key, shift_id, created_by)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            """, orderId, type, method, amount, tendered, change,
                Objects.toString(p.get("transactionReference"), null), key, shiftId, username);
        if ("CASH".equals(method) && ("ADVANCE".equals(type) || "REFUND".equals(type))) {
            shifts.recordCashMovement(shiftId, new PosCashMovementRequest(
                    "REFUND".equals(type) ? "CASH_OUT" : "CASH_IN", amount,
                    "PO-" + type + "-" + orderId + "-" + key, "Prescription order " + type.toLowerCase(Locale.ROOT) + " " + orderId
            ), username, role);
        }
    }

    private BigDecimal validatePayment(Map<String,Object> p) {
        String method = Objects.toString(p.get("paymentMethod"), "").trim().toUpperCase(Locale.ROOT);
        if (!Set.of("CASH","UPI","CARD").contains(method)) throw new IllegalArgumentException("Payment method must be Cash, UPI or Card.");
        BigDecimal amount = new BigDecimal(Objects.toString(p.get("amount"), "0")).setScale(2, RoundingMode.HALF_UP);
        if (amount.signum() <= 0) throw new IllegalArgumentException("Payment amount must be greater than zero.");
        if (method.equals("CASH") && p.get("tenderedAmount") != null
                && new BigDecimal(p.get("tenderedAmount").toString()).compareTo(amount) < 0)
            throw new IllegalArgumentException("Cash tendered cannot be less than the payment amount.");
        return amount;
    }

    private PosPaymentRequest payment(String method, BigDecimal amount, String reference) {
        PosPaymentRequest p = new PosPaymentRequest();
        p.setPaymentMethod(method);
        p.setAmount(amount);
        p.setTenderedAmount(amount);
        p.setTransactionReference(reference);
        return p;
    }

    private void insertStatus(Long id, String from, String to, String note, String username) {
        jdbc.update("INSERT INTO pos_prescription_order_status_history (order_id, from_status, to_status, note, changed_by) VALUES (?, ?, ?, ?, ?)",
                id, from, to, note, username);
    }

    private void changeStatus(Long id, String from, String to, String note, String username) {
        jdbc.update("UPDATE pos_prescription_orders SET status = ?, updated_at = CURRENT_TIMESTAMP WHERE id = ?", to, id);
        insertStatus(id, from, to, note, username);
    }

    private String requiredText(String value, String label) {
        if (value == null || value.trim().isEmpty()) throw new IllegalArgumentException(label + " is required.");
        return value.trim();
    }
}
