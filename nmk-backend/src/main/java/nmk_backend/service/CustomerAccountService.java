package nmk_backend.service;

import nmk_backend.entity.Customer;
import nmk_backend.repository.CustomerRepository;
import java.util.Locale;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service
public class CustomerAccountService {
    private final JdbcTemplate jdbcTemplate;
    private final CustomerRepository customerRepository;

    public CustomerAccountService(
        JdbcTemplate jdbcTemplate,
        CustomerRepository customerRepository) {
    this.jdbcTemplate = jdbcTemplate;
    this.customerRepository = customerRepository;
}
    @Transactional(readOnly = true)
    public Map<String, Object> getWalletBalance(String phone) {
        String key = normalizeIndianMobile(phone);
        java.math.BigDecimal balance = jdbcTemplate.query(
                "SELECT balance FROM customer_wallet_accounts WHERE CAST(RIGHT(REGEXP_REPLACE(COALESCE(customer_key, ''), '[^0-9]', ''), 10) AS BINARY) = CAST(? AS BINARY)",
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
        if (locationIds != null && locationIds.isEmpty()) return Page.empty(pageable);
        String normalizedPeriod = period == null ? "ALL" : period.trim().toUpperCase(java.util.Locale.ROOT);
        int months = switch (normalizedPeriod) {
            case "MONTH" -> 1;
            case "6MONTHS" -> 6;
            case "YEAR" -> 12;
            case "ALL" -> 0;
            case "WEEK" -> 0;
            default -> throw new IllegalArgumentException("Period must be ALL, WEEK, MONTH, 6MONTHS or YEAR.");
        };
        int days = "WEEK".equals(normalizedPeriod) ? 7 : 0;
        List<Object> args = new ArrayList<>();
        String onlineScope = scope("o.inventory_location_id", locationIds, args);
        String posScope = scope("s.location_id", locationIds, args);
        String rows = customerRows(onlineScope, posScope, months, days);
        String sql = """
            SELECT customer_key AS customerKey,
                   MAX(customer_name) AS customerName,
                   MAX(email) AS email,
                   MAX(phone) AS phone,
                   (SELECT r.customer_id FROM customer_identity_registry r
                    WHERE CAST(r.customer_key AS BINARY) = CAST(customer_rows.customer_key AS BINARY)) AS customerId,
                   SUM(online_orders) AS onlineOrders,
                   SUM(in_store_sales) AS inStoreSales,
                   SUM(total_orders) AS totalOrders,
                   SUM(total_spent) AS totalSpent,
                   SUM(pending_balance) AS pendingBalance,
                   COALESCE((SELECT wa.balance FROM customer_wallet_accounts wa
                             WHERE CAST(RIGHT(REGEXP_REPLACE(COALESCE(wa.customer_key, ''), '[^0-9]', ''), 10) AS BINARY) = CAST(customer_rows.customer_key AS BINARY)
                             LIMIT 1), 0.00) AS walletBalance,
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
            String customerId = rs.getString("customerId");
            customer.put("id", customerId);
            customer.put("customerKey", key);
            customer.put("customerId", customerId);
            customer.put("customerName", rs.getString("customerName"));
            customer.put("email", rs.getString("email"));
            customer.put("phone", normalizeCustomerPhone(rs.getString("phone")));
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
            """ + (months > 0 ? " AND o.order_date >= DATE_SUB(CURRENT_TIMESTAMP, INTERVAL " + months + " MONTH) " : "") + (days > 0 ? " AND o.order_date >= DATE_SUB(CURRENT_TIMESTAMP, INTERVAL " + days + " DAY) " : "") + countOnlineScope + """
                GROUP BY customer_key
                UNION
                SELECT RIGHT(REGEXP_REPLACE(COALESCE(s.customer_phone, ''), '[^0-9]', ''), 10) AS customer_key
                FROM pos_sales s
                WHERE s.status = 'COMPLETED'
                  AND LENGTH(REGEXP_REPLACE(COALESCE(s.customer_phone, ''), '[^0-9]', '')) >= 10
            """ + (months > 0 ? " AND s.created_at >= DATE_SUB(CURRENT_TIMESTAMP, INTERVAL " + months + " MONTH) " : "") + (days > 0 ? " AND s.created_at >= DATE_SUB(CURRENT_TIMESTAMP, INTERVAL " + days + " DAY) " : "") + countPosScope + """
                GROUP BY customer_key
            ) customer_keys
            """;
        Long total = jdbcTemplate.queryForObject(countSql, Long.class, countArgs.toArray());
        return new PageImpl<>(content, pageable, total == null ? 0 : total);
    }

    @Transactional(readOnly = true)
    public Page<Map<String, Object>> getCustomerDirectory(Pageable pageable) {
        Page<Customer> records = customerRepository.findAll(pageable);
        List<Map<String, Object>> content = records.getContent().stream().map(customer -> {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", customer.getId());
            item.put("name", customer.getName() == null || customer.getName().isBlank()
                    ? customer.getCustomerName() : customer.getName());
            String primaryPhone = customer.getMobileNormalized() == null || customer.getMobileNormalized().isBlank()
                    ? customer.getMobileNumber() : customer.getMobileNormalized();
            item.put("phone", normalizeCustomerPhone(primaryPhone));
            item.put("email", customer.getEmail());
            return item;
        }).toList();
        return new PageImpl<>(content, pageable, records.getTotalElements());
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
                   MAX(r.customer_id) AS customer_id,
                   COUNT(*) AS online_orders,
                   SUM(CASE WHEN UPPER(COALESCE(o.payment_status, '')) = 'PAID'
                            THEN COALESCE(o.total_amount, 0) ELSE 0 END) AS total_spent,
                   0 AS pending_balance,
                   COALESCE(MAX(wa.balance), 0.00) AS wallet_balance,
                   MAX(o.order_date) AS last_purchase
            FROM customer_orders o
            LEFT JOIN customer_wallet_accounts wa
              ON CAST(RIGHT(REGEXP_REPLACE(COALESCE(wa.customer_key, ''), '[^0-9]', ''), 10) AS BINARY) = CAST(RIGHT(REGEXP_REPLACE(COALESCE(o.phone, ''), '[^0-9]', ''), 10) AS BINARY)
            LEFT JOIN customer_identity_registry r
              ON CAST(r.customer_key AS BINARY) = CAST(RIGHT(REGEXP_REPLACE(COALESCE(o.phone, ''), '[^0-9]', ''), 10) AS BINARY)
            WHERE LENGTH(REGEXP_REPLACE(COALESCE(o.phone, ''), '[^0-9]', '')) >= 10
            GROUP BY customer_key
            ORDER BY last_purchase DESC, customer_key ASC
            LIMIT ? OFFSET ?
            """;
        List<Map<String, Object>> content = jdbcTemplate.query(sql, (rs, row) -> {
            Map<String, Object> customer = new LinkedHashMap<>();
            String key = rs.getString("customer_key");
            String customerId = rs.getString("customer_id");
            customer.put("id", customerId);
            customer.put("customerKey", key);
            customer.put("customerId", customerId);
            customer.put("customerName", rs.getString("customer_name"));
            customer.put("email", rs.getString("email"));
            customer.put("phone", normalizeCustomerPhone(rs.getString("phone")));
            customer.put("onlineOrders", rs.getLong("online_orders"));
            customer.put("inStoreSales", 0L);
            customer.put("totalOrders", rs.getLong("online_orders"));
            customer.put("totalSpent", rs.getBigDecimal("total_spent"));
            customer.put("pendingBalance", rs.getBigDecimal("pending_balance"));
            customer.put("walletBalance", rs.getBigDecimal("wallet_balance"));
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
        String lastTen = normalizeIndianMobile(customerKey);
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

    private String normalizeIndianMobile(String phone) {
        String value = phone == null ? "" : phone.trim();
        if (value.isEmpty() || !value.matches("[+0-9()\\s-]+")) {
            throw new IllegalArgumentException("Enter a valid 10-digit Indian mobile number, optionally with the +91 country code.");
        }
        String digits = value.replaceAll("[^0-9]", "");
        if (digits.length() == 10) return digits;
        if (digits.length() == 12 && digits.startsWith("91")) return digits.substring(2);
        throw new IllegalArgumentException("Enter a valid 10-digit Indian mobile number, optionally with the +91 country code.");
    }

    private String normalizeCustomerPhone(String phone) {
        if (phone == null || phone.isBlank()) return null;
        try {
            return normalizeIndianMobile(phone);
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    private String customerRows(String onlineScope, String posScope, int months, int days) {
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
            """ + (months > 0 ? " AND o.order_date >= DATE_SUB(CURRENT_TIMESTAMP, INTERVAL " + months + " MONTH) " : "") + (days > 0 ? " AND o.order_date >= DATE_SUB(CURRENT_TIMESTAMP, INTERVAL " + days + " DAY) " : "") + onlineScope + """
            GROUP BY customer_key
            UNION ALL
            SELECT RIGHT(REGEXP_REPLACE(COALESCE(s.customer_phone, ''), '[^0-9]', ''), 10) AS customer_key,
                   MAX(s.customer_name) AS customer_name,
                   NULL AS email,
                   MAX(s.customer_phone) AS phone,
                   0 AS online_orders,
                   COUNT(*) AS in_store_sales,
                   COUNT(*) AS total_orders,
                   SUM(GREATEST(COALESCE(s.grand_total, 0) - COALESCE(s.balance_due, 0), 0)) AS total_spent,
                   SUM(COALESCE(s.balance_due, 0)) AS pending_balance,
                   MAX(s.created_at) AS last_purchase
            FROM pos_sales s
            WHERE s.status = 'COMPLETED'
              AND LENGTH(REGEXP_REPLACE(COALESCE(s.customer_phone, ''), '[^0-9]', '')) >= 10
            """ + (months > 0 ? " AND s.created_at >= DATE_SUB(CURRENT_TIMESTAMP, INTERVAL " + months + " MONTH) " : "") + (days > 0 ? " AND s.created_at >= DATE_SUB(CURRENT_TIMESTAMP, INTERVAL " + days + " DAY) " : "") + posScope + """
            GROUP BY customer_key
            """;
    }


    private String scope(String column, Collection<Long> locationIds, List<Object> args) {
        if (locationIds == null) return "";
        args.addAll(locationIds);
        return " AND " + column + " IN (" + String.join(",", java.util.Collections.nCopies(locationIds.size(), "?")) + ") ";
    }
    @Transactional(readOnly = true)
    public Map<String, Object> getCustomerProfile(String phone) {
        String normalized = normalizeMobile(phone);
        Customer customer = customerRepository.findByMobileNormalized(normalized).orElse(null);
        Map<String, Object> profile = new LinkedHashMap<>();
        profile.put("phone", normalized);
        profile.put("name", customer == null ? null : customer.getName());
        profile.put("age", customer == null ? null : customer.getAge());
        profile.put("gender", customer == null ? null : customer.getGender());
        profile.put("profession", customer == null ? null : customer.getProfession());
        profile.put("address", customer == null ? null : customer.getAddress());
        profile.put("eyePowerProfile", customer == null ? null : customer.getEyePowerProfile());
        profile.put("additionalDescription", customer == null ? null : customer.getAdditionalDescription());
        profile.put("exists", customer != null);
        return profile;
    }

    @Transactional
    public Map<String, Object> saveCustomerProfile(String phone, Map<String, Object> request) {
        String normalized = normalizeMobile(phone);
        Customer customer = findOrCreate(null, null, normalized);
        Object rawAge = request.get("age");
        if (rawAge != null && !String.valueOf(rawAge).isBlank()) {
            int age;
            try {
                age = new java.math.BigDecimal(String.valueOf(rawAge)).intValueExact();
            } catch (RuntimeException ex) {
                throw new IllegalArgumentException("Age must be a whole number.");
            }
            if (age < 1 || age > 120) throw new IllegalArgumentException("Age must be between 1 and 120.");
            customer.setAge(age);
        }
        updateProfileText(request, "name", 150, customer::setName);
        updateProfileText(request, "gender", 40, customer::setGender);
        updateProfileText(request, "profession", 100, customer::setProfession);
        updateProfileText(request, "address", 1000, customer::setAddress);
        if (request.containsKey("eyePowerProfile") && request.get("eyePowerProfile") != null) {
            validateEyePowerProfile(String.valueOf(request.get("eyePowerProfile")));
        }
        updateProfileText(request, "eyePowerProfile", 4000, customer::setEyePowerProfile);
        updateProfileText(request, "additionalDescription", 2000, customer::setAdditionalDescription);
        customerRepository.save(customer);
        return getCustomerProfile(normalized);
    }

    private void validateEyePowerProfile(String json) {
        try {
            com.fasterxml.jackson.databind.JsonNode root = new com.fasterxml.jackson.databind.ObjectMapper().readTree(json);
            boolean split = root.has("oldPower") || root.has("arPower") || root.has("finalPower");
            List<String> sections = split ? List.of("oldPower", "arPower", "finalPower") : List.of("");
            for (String section : sections) {
                com.fasterxml.jackson.databind.JsonNode reading = section.isEmpty() ? root : root.path(section);
                for (String eye : List.of("right", "left")) {
                    com.fasterxml.jackson.databind.JsonNode row = reading.path(eye);
                    validatePowerValue(row.path("sph"), new java.math.BigDecimal("-20"), new java.math.BigDecimal("20"), "SPH");
                    validatePowerValue(row.path("cyl"), new java.math.BigDecimal("-6"), java.math.BigDecimal.ZERO, "CYL");
                    validateAddPowerValue(row.path("add"));
                    String cyl = row.path("cyl").asText("").trim();
                    String axis = row.path("axis").asText("").trim();
                    if (cyl.isEmpty() != axis.isEmpty()) {
                        throw new IllegalArgumentException("CYL and Axis must both be entered or both left empty.");
                    }
                    if (!axis.isEmpty()) {
                        int value = Integer.parseInt(axis);
                        if (value < 0 || value > 180) throw new IllegalArgumentException("Axis must be between 0 and 180.");
                    }
                }
            }
        } catch (IllegalArgumentException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new IllegalArgumentException("Saved eye-power profile must contain valid power details.");
        }
    }

    private void validateAddPowerValue(com.fasterxml.jackson.databind.JsonNode raw) {
        String value = raw == null || raw.isMissingNode() || raw.isNull() ? "" : raw.asText("").trim();
        if (value.isEmpty()) return;
        java.math.BigDecimal number;
        try { number = new java.math.BigDecimal(value); }
        catch (NumberFormatException ex) { throw new IllegalArgumentException("ADD must be a valid number."); }
        if (number.compareTo(java.math.BigDecimal.ZERO) != 0
                && (number.compareTo(new java.math.BigDecimal("0.75")) < 0
                || number.compareTo(new java.math.BigDecimal("3.50")) > 0
                || number.multiply(new java.math.BigDecimal("4")).stripTrailingZeros().scale() > 0)) {
            throw new IllegalArgumentException("ADD must be 0.00 or between +0.75 and +3.50 in 0.25 steps.");
        }
    }

    private void validatePowerValue(com.fasterxml.jackson.databind.JsonNode raw,
                                    java.math.BigDecimal min, java.math.BigDecimal max, String label) {
        String value = raw == null || raw.isMissingNode() || raw.isNull() ? "" : raw.asText("").trim();
        if (value.isEmpty()) return;
        java.math.BigDecimal number;
        try { number = new java.math.BigDecimal(value); }
        catch (NumberFormatException ex) { throw new IllegalArgumentException(label + " must be a valid number."); }
        if (number.compareTo(min) < 0 || number.compareTo(max) > 0
                || number.multiply(new java.math.BigDecimal("4")).stripTrailingZeros().scale() > 0) {
            throw new IllegalArgumentException(label + " must be within " + min + " to " + max + " in 0.25 steps.");
        }
    }

    private void updateProfileText(Map<String, Object> request, String key, int maxLength,
                                   java.util.function.Consumer<String> setter) {
        Object raw = request.get(key);
        if (raw == null) return;
        String value = String.valueOf(raw).trim();
        if (value.isEmpty()) return;
        if (value.length() > maxLength) {
            throw new IllegalArgumentException(key + " must be " + maxLength + " characters or fewer.");
        }
        setter.accept(value);
    }

    @Transactional
public Customer findOrCreate(String name, String email, String mobile) {
    String normalized = normalizeMobile(mobile);
    if (normalized == null) return null;

    Customer customer = customerRepository.findByMobileNormalized(normalized)
            .orElseGet(() -> {
                Customer created = new Customer();
                created.setMobileNormalized(normalized);
                created.setMobileNumber(mobile.trim());
                return created;
            });

    String cleanName = clean(name);
    String cleanEmail = clean(email);

    if (cleanName != null) {
        customer.setName(cleanName);
    } else if (customer.getName() == null || customer.getName().isBlank()) {
        // A mobile-linked customer must satisfy legacy schemas that require a name.
        customer.setName("Customer");
    }
    if (cleanEmail != null) {
        customer.setEmail(cleanEmail.toLowerCase(Locale.ROOT));
    }

    if (customer.getMobileNumber() == null
            || customer.getMobileNumber().isBlank()) {
        customer.setMobileNumber(mobile.trim());
    }

    return customerRepository.save(customer);
}

public static String normalizeMobile(String mobile) {
    if (mobile == null || mobile.isBlank()) return null;

    String digits = mobile.replaceAll("[^0-9]", "");

    if (digits.length() == 12 && digits.startsWith("91")) {
        digits = digits.substring(2);
    }

    if (digits.length() < 7 || digits.length() > 15) {
        throw new IllegalArgumentException(
                "Enter a valid customer mobile number");
    }

    return digits;
}

private String clean(String value) {
    return value == null || value.isBlank() ? null : value.trim();
}
}
