package nmk_backend.service;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service
public class CustomerAccountService {
    private final JdbcTemplate jdbcTemplate;

    public CustomerAccountService(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Transactional(readOnly = true)
    public Map<String, Object> getWalletBalance(String phone) {
        String digits = phone == null ? "" : phone.replaceAll("[^0-9]", "");
        if (digits.length() < 10 || digits.length() > 15) throw new IllegalArgumentException("Enter a valid customer mobile number.");
        String key = digits.substring(digits.length() - 10);
        java.math.BigDecimal balance = jdbcTemplate.query(
                "SELECT balance FROM customer_wallet_accounts WHERE customer_key = ?",
                rs -> rs.next() ? rs.getBigDecimal(1) : java.math.BigDecimal.ZERO, key);
        return Map.of("customerKey", key, "walletBalance", balance == null ? java.math.BigDecimal.ZERO : balance);
    }

    @Transactional(readOnly = true)
    public Page<Map<String, Object>> getCustomers(Pageable pageable) {
        return getCustomers(pageable, null, "ALL");
    }

    @Transactional(readOnly = true)
    public Page<Map<String, Object>> getCustomers(Pageable pageable, Collection<Long> locationIds) {
        return getCustomers(pageable, locationIds, "ALL");
    }

    @Transactional(readOnly = true)
    public Page<Map<String, Object>> getCustomers(Pageable pageable, Collection<Long> locationIds, String period) {
        return getCustomers(pageable, locationIds, period, null, null);
    }

    @Transactional(readOnly = true)
    public Page<Map<String, Object>> getCustomers(Pageable pageable, Collection<Long> locationIds, String period,
                                                   String dateFrom, String dateTo) {
        if (locationIds != null && locationIds.isEmpty()) return Page.empty(pageable);
        java.time.LocalDate from = parseCustomerDate(dateFrom);
        java.time.LocalDate to = parseCustomerDate(dateTo);
        if ((from == null) != (to == null)) throw new IllegalArgumentException("Select both From and To dates.");
        if (from != null && to.isBefore(from)) throw new IllegalArgumentException("To date cannot be earlier than From date.");
        int months = from != null ? 0 : switch (period == null ? "ALL" : period.trim().toUpperCase(java.util.Locale.ROOT)) {
            case "MONTH" -> 1;
            case "6MONTHS" -> 6;
            case "YEAR" -> 12;
            case "ALL" -> 0;
            default -> throw new IllegalArgumentException("Period must be ALL, MONTH, 6MONTHS or YEAR.");
        };
        String onlineDateFilter = from == null ? "" : " AND o.order_date >= '" + from + " 00:00:00' AND o.order_date < DATE_ADD('" + to + "', INTERVAL 1 DAY) ";
        String posDateFilter = from == null ? "" : " AND s.created_at >= '" + from + " 00:00:00' AND s.created_at < DATE_ADD('" + to + "', INTERVAL 1 DAY) ";
        List<Object> args = new ArrayList<>();
        String onlineScope = scope("o.inventory_location_id", locationIds, args);
        String posScope = scope("s.location_id", locationIds, args);
        String rows = customerRows(onlineScope, posScope, months, onlineDateFilter, posDateFilter);
        String sql = """
            SELECT customer_key AS customerKey,
                   MAX(customer_name) AS customerName,
                   MAX(email) AS email,
                   MAX(phone) AS phone,
                   SUM(online_orders) AS onlineOrders,
                   SUM(in_store_sales) AS inStoreSales,
                   SUM(total_orders) AS totalOrders,
                   SUM(total_spent) AS totalSpent,
                   SUM(pending_balance) AS pendingBalance,
                   COALESCE((SELECT wa.balance FROM customer_wallet_accounts wa
                             WHERE wa.customer_key COLLATE utf8mb4_unicode_ci = customer_rows.customer_key COLLATE utf8mb4_unicode_ci), 0.00) AS walletBalance,
                   CASE WHEN SUM(online_orders) > 0 AND SUM(in_store_sales) > 0 THEN 'BOTH'
                        WHEN SUM(online_orders) > 0 THEN 'ONLINE' ELSE 'IN_STORE' END AS channel
            FROM (
            """ + rows + """
            ) customer_rows
            GROUP BY customer_key
            ORDER BY MAX(last_purchase) DESC, customer_key ASC
            LIMIT ? OFFSET ?
            """;
        args.add(pageable.getPageSize());
        args.add(pageable.getOffset());
        List<Map<String, Object>> content = jdbcTemplate.query(sql, (rs, row) -> {
            Map<String, Object> customer = new LinkedHashMap<>();
            String key = rs.getString("customerKey");
            customer.put("id", key);
            customer.put("customerKey", key);
            customer.put("customerId", buildCustomerId(key));
            customer.put("customerId", buildCustomerId(key));
            customer.put("customerName", rs.getString("customerName"));
            customer.put("email", rs.getString("email"));
            customer.put("phone", rs.getString("phone"));
            customer.put("onlineOrders", rs.getLong("onlineOrders"));
            customer.put("inStoreSales", rs.getLong("inStoreSales"));
            customer.put("totalOrders", rs.getLong("totalOrders"));
            customer.put("totalSpent", rs.getBigDecimal("totalSpent"));
            customer.put("pendingBalance", rs.getBigDecimal("pendingBalance"));
            customer.put("walletBalance", rs.getBigDecimal("walletBalance"));
            customer.put("channel", rs.getString("channel"));
            return customer;
        }, args.toArray());
        List<Object> countArgs = new ArrayList<>();
        String countOnlineScope = scope("o.inventory_location_id", locationIds, countArgs);
        String countPosScope = scope("s.location_id", locationIds, countArgs);
        String countSql = """
            SELECT COUNT(*) FROM (
                SELECT RIGHT(REGEXP_REPLACE(COALESCE(o.phone, ''), '[^0-9]', ''), 10) AS customer_key
                FROM customer_orders o
                WHERE LENGTH(REGEXP_REPLACE(COALESCE(o.phone, ''), '[^0-9]', '')) >= 10
            """ + (months > 0 ? " AND o.order_date >= DATE_SUB(CURRENT_TIMESTAMP, INTERVAL " + months + " MONTH) " : "") + onlineDateFilter + countOnlineScope + """
                GROUP BY customer_key
                UNION
                SELECT RIGHT(REGEXP_REPLACE(COALESCE(s.customer_phone, ''), '[^0-9]', ''), 10) AS customer_key
                FROM pos_sales s
                WHERE s.status = 'COMPLETED'
                  AND LENGTH(REGEXP_REPLACE(COALESCE(s.customer_phone, ''), '[^0-9]', '')) >= 10
            """ + (months > 0 ? " AND s.created_at >= DATE_SUB(CURRENT_TIMESTAMP, INTERVAL " + months + " MONTH) " : "") + posDateFilter + countPosScope + """
                GROUP BY customer_key
            ) customer_keys
            """;
        Long total = jdbcTemplate.queryForObject(countSql, Long.class, countArgs.toArray());
        return new PageImpl<>(content, pageable, total == null ? 0 : total);
    }

    /**
     * Online-store customer directory. Kept separate from the combined POS directory
     * so the Admin Dashboard never presents walk-in-only customers as website customers.
     */
    @Transactional(readOnly = true)
    public Page<Map<String, Object>> getOnlineCustomers(Pageable pageable) {
        String sql = """
            SELECT RIGHT(REGEXP_REPLACE(COALESCE(o.phone, ''), '[^0-9]', ''), 10) AS customer_key,
                   MAX(o.customer_name) AS customer_name,
                   MAX(o.email) AS email,
                   MAX(o.phone) AS phone,
                   COUNT(*) AS online_orders,
                   SUM(CASE WHEN UPPER(COALESCE(o.payment_status, '')) = 'PAID'
                            THEN COALESCE(o.total_amount, 0) ELSE 0 END) AS total_spent,
                   0 AS pending_balance,
                   MAX(o.order_date) AS last_purchase
            FROM customer_orders o
            WHERE LENGTH(REGEXP_REPLACE(COALESCE(o.phone, ''), '[^0-9]', '')) >= 10
            GROUP BY customer_key
            ORDER BY last_purchase DESC, customer_key ASC
            LIMIT ? OFFSET ?
            """;
        List<Map<String, Object>> content = jdbcTemplate.query(sql, (rs, row) -> {
            Map<String, Object> customer = new LinkedHashMap<>();
            String key = rs.getString("customer_key");
            customer.put("id", key);
            customer.put("customerKey", key);
            customer.put("customerName", rs.getString("customer_name"));
            customer.put("email", rs.getString("email"));
            customer.put("phone", rs.getString("phone"));
            customer.put("onlineOrders", rs.getLong("online_orders"));
            customer.put("inStoreSales", 0L);
            customer.put("totalOrders", rs.getLong("online_orders"));
            customer.put("totalSpent", rs.getBigDecimal("total_spent"));
            customer.put("channel", "ONLINE");
            return customer;
        }, pageable.getPageSize(), pageable.getOffset());
        Long total = jdbcTemplate.queryForObject("""
            SELECT COUNT(*) FROM (
                SELECT RIGHT(REGEXP_REPLACE(COALESCE(o.phone, ''), '[^0-9]', ''), 10) AS customer_key
                FROM customer_orders o
                WHERE LENGTH(REGEXP_REPLACE(COALESCE(o.phone, ''), '[^0-9]', '')) >= 10
                GROUP BY customer_key
            ) online_customer_keys
            """, Long.class);
        return new PageImpl<>(content, pageable, total == null ? 0 : total);
    }

    @Transactional(readOnly = true)
    public Page<Map<String, Object>> getOnlinePurchaseHistory(String customerKey, Pageable pageable) {
        String digits = customerKey == null ? "" : customerKey.replaceAll("[^0-9]", "");
        if (digits.length() < 10 || digits.length() > 15) {
            throw new IllegalArgumentException("A valid customer phone number is required.");
        }
        String lastTen = digits.substring(digits.length() - 10);
        String sql = """
            SELECT CONCAT('ONLINE-', o.id) AS purchase_id,
                   CONCAT('Online order #', o.id) AS reference,
                   o.order_date AS purchase_date,
                   'ONLINE' AS channel,
                   o.total_amount AS total,
                   CONCAT_WS(' / ', NULLIF(o.order_status, ''), NULLIF(o.payment_status, '')) AS status
            FROM customer_orders o
            WHERE RIGHT(REGEXP_REPLACE(COALESCE(o.phone, ''), '[^0-9]', ''), 10) = ?
            ORDER BY o.order_date DESC, o.id DESC
            LIMIT ? OFFSET ?
            """;
        List<Map<String, Object>> content = jdbcTemplate.query(sql, (rs, row) -> {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", rs.getString("purchase_id"));
            item.put("reference", rs.getString("reference"));
            Timestamp date = rs.getTimestamp("purchase_date");
            item.put("date", date == null ? null : date.toLocalDateTime());
            item.put("channel", rs.getString("channel"));
            item.put("total", rs.getBigDecimal("total"));
            item.put("status", rs.getString("status"));
            return item;
        }, lastTen, pageable.getPageSize(), pageable.getOffset());
        Long total = jdbcTemplate.queryForObject("""
            SELECT COUNT(*) FROM customer_orders o
            WHERE RIGHT(REGEXP_REPLACE(COALESCE(o.phone, ''), '[^0-9]', ''), 10) = ?
            """, Long.class, lastTen);
        return new PageImpl<>(content, pageable, total == null ? 0 : total);
    }

    @Transactional(readOnly = true)
    public Page<Map<String, Object>> getPurchaseHistory(String customerKey, Pageable pageable) {
        String digits = customerKey == null ? "" : customerKey.replaceAll("[^0-9]", "");
        if (digits.length() < 10 || digits.length() > 15) {
            throw new IllegalArgumentException("A valid customer phone number is required.");
        }
        String lastTen = digits.substring(digits.length() - 10);
        String sql = """
            SELECT purchase_id AS purchaseId, reference, purchase_date AS purchaseDate,
                   channel, total, status
            FROM (
                SELECT CONCAT('ONLINE-', o.id) AS purchase_id,
                       CONCAT('Online order #', o.id) AS reference,
                       o.order_date AS purchase_date,
                       'ONLINE' AS channel,
                       o.total_amount AS total,
                       CONCAT_WS(' / ', NULLIF(o.order_status, ''), NULLIF(o.payment_status, '')) AS status
                FROM customer_orders o
                WHERE RIGHT(REGEXP_REPLACE(COALESCE(o.phone, ''), '[^0-9]', ''), 10) = ?
                UNION ALL
                SELECT CONCAT('POS-', s.id) AS purchase_id,
                       s.invoice_number AS reference,
                       s.created_at AS purchase_date,
                       'IN_STORE' AS channel,
                       s.grand_total AS total,
                       s.status AS status
                FROM pos_sales s
                WHERE s.status = 'COMPLETED'
                  AND RIGHT(REGEXP_REPLACE(COALESCE(s.customer_phone, ''), '[^0-9]', ''), 10) = ?
            ) purchases
            ORDER BY purchase_date DESC, purchase_id DESC
            LIMIT ? OFFSET ?
            """;
        List<Map<String, Object>> content = jdbcTemplate.query(sql, (rs, row) -> {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", rs.getString("purchaseId"));
            item.put("reference", rs.getString("reference"));
            Timestamp date = rs.getTimestamp("purchaseDate");
            item.put("date", date == null ? null : date.toLocalDateTime());
            item.put("channel", rs.getString("channel"));
            item.put("total", rs.getBigDecimal("total"));
            item.put("status", rs.getString("status"));
            return item;
        }, lastTen, lastTen, pageable.getPageSize(), pageable.getOffset());
        Long total = jdbcTemplate.queryForObject("""
            SELECT
              (SELECT COUNT(*) FROM customer_orders o
               WHERE RIGHT(REGEXP_REPLACE(COALESCE(o.phone, ''), '[^0-9]', ''), 10) = ?)
              +
              (SELECT COUNT(*) FROM pos_sales s
               WHERE s.status = 'COMPLETED'
                 AND RIGHT(REGEXP_REPLACE(COALESCE(s.customer_phone, ''), '[^0-9]', ''), 10) = ?)
            """, Long.class, lastTen, lastTen);
        return new PageImpl<>(content, pageable, total == null ? 0 : total);
    }

    private java.time.LocalDate parseCustomerDate(String value) {
        if (value == null || value.isBlank()) return null;
        try { return java.time.LocalDate.parse(value.trim()); }
        catch (java.time.format.DateTimeParseException ex) { throw new IllegalArgumentException("Dates must use YYYY-MM-DD format."); }
    }

    private String customerRows(String onlineScope, String posScope, int months, String onlineDateFilter, String posDateFilter) {
        return """
            SELECT RIGHT(REGEXP_REPLACE(COALESCE(o.phone, ''), '[^0-9]', ''), 10) AS customer_key,
                   MAX(o.customer_name) AS customer_name,
                   MAX(o.email) AS email,
                   MAX(o.phone) AS phone,
                   COUNT(*) AS online_orders,
                   0 AS in_store_sales,
                   COUNT(*) AS total_orders,
                   SUM(CASE WHEN UPPER(COALESCE(o.payment_status, '')) = 'PAID'
                            THEN COALESCE(o.total_amount, 0) ELSE 0 END) AS total_spent,
                   0 AS pending_balance,
                   MAX(o.order_date) AS last_purchase
            FROM customer_orders o
            WHERE LENGTH(REGEXP_REPLACE(COALESCE(o.phone, ''), '[^0-9]', '')) >= 10
            """ + (months > 0 ? " AND o.order_date >= DATE_SUB(CURRENT_TIMESTAMP, INTERVAL " + months + " MONTH) " : "") + onlineDateFilter + onlineScope + """
            GROUP BY customer_key
            UNION ALL
            SELECT RIGHT(REGEXP_REPLACE(COALESCE(s.customer_phone, ''), '[^0-9]', ''), 10) AS customer_key,
                   MAX(s.customer_name) AS customer_name,
                   NULL AS email,
                   MAX(s.customer_phone) AS phone,
                   0 AS online_orders,
                   COUNT(*) AS in_store_sales,
                   COUNT(*) AS total_orders,
                   SUM(COALESCE(s.grand_total, 0)) AS total_spent,
                   SUM(COALESCE(s.balance_due, 0)) AS pending_balance,
                   MAX(s.created_at) AS last_purchase
            FROM pos_sales s
            WHERE s.status = 'COMPLETED'
              AND LENGTH(REGEXP_REPLACE(COALESCE(s.customer_phone, ''), '[^0-9]', '')) >= 10
            """ + (months > 0 ? " AND s.created_at >= DATE_SUB(CURRENT_TIMESTAMP, INTERVAL " + months + " MONTH) " : "") + posDateFilter + posScope + """
            GROUP BY customer_key
            """;
    }


    /**
     * Stable, non-reversible customer identifier derived from the normalized
     * last 10 digits used to merge the same mobile across POS and online sales.
     */
    private String buildCustomerId(String customerKey) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(("NMK-CUSTOMER:" + customerKey).getBytes(StandardCharsets.UTF_8));
            int code = new java.math.BigInteger(1, digest)
                    .mod(java.math.BigInteger.valueOf(10_000)).intValue();
            return "NMK-" + String.format(java.util.Locale.ROOT, "%04d", code);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 is not available", ex);
        }
    }

    private String scope(String column, Collection<Long> locationIds, List<Object> args) {
        if (locationIds == null) return "";
        args.addAll(locationIds);
        return " AND " + column + " IN (" + String.join(",", java.util.Collections.nCopies(locationIds.size(), "?")) + ") ";
    }
}
