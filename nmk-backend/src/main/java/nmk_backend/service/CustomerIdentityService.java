package nmk_backend.service;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Locale;

@Service
public class CustomerIdentityService {

    private final JdbcTemplate jdbcTemplate;

    public CustomerIdentityService(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Transactional
    public String getOrCreateCustomerId(String phone) {
        String customerKey = normalizeCustomerKey(phone);

        jdbcTemplate.update(
                "INSERT IGNORE INTO customer_identity_sequence (id, next_value) VALUES (1, 1)"
        );

        List<String> existing = findCustomerId(customerKey, false);
        if (!existing.isEmpty()) {
            return existing.get(0);
        }

        Integer nextValue = jdbcTemplate.queryForObject(
                "SELECT next_value FROM customer_identity_sequence WHERE id = 1 FOR UPDATE",
                Integer.class
        );
        if (nextValue == null) {
            throw new IllegalStateException("Customer ID sequence is not initialized.");
        }

        // Use a current locking read after the sequence lock. Another transaction
        // may have registered this same phone while this transaction was waiting.
        existing = findCustomerId(customerKey, true);
        if (!existing.isEmpty()) {
            return existing.get(0);
        }

        if (nextValue < 1 || nextValue > 9999) {
            throw new IllegalStateException(
                    "The four-digit NMK customer ID capacity (NMK-0001 to NMK-9999) has been reached."
            );
        }

        String customerId = String.format(Locale.ROOT, "NMK-%04d", nextValue);
        jdbcTemplate.update(
                "UPDATE customer_identity_sequence SET next_value = ? WHERE id = 1",
                nextValue + 1
        );
        jdbcTemplate.update(
                "INSERT INTO customer_identity_registry (customer_key, customer_id, created_at) VALUES (?, ?, CURRENT_TIMESTAMP)",
                customerKey,
                customerId
        );

        return customerId;
    }

    public String normalizeCustomerKey(String phone) {
        String value = phone == null ? "" : phone.trim();
        if (value.isEmpty() || !value.matches("[+0-9()\\\\s-]+")) {
            throw new IllegalArgumentException("Enter a valid 10-digit Indian mobile number, optionally with the +91 country code.");
        }
        String digits = value.replaceAll("[^0-9]", "");
        if (digits.length() == 10) {
            return digits;
        }
        if (digits.length() == 12 && digits.startsWith("91")) {
            return digits.substring(2);
        }
        throw new IllegalArgumentException("Enter a valid 10-digit Indian mobile number, optionally with the +91 country code.");
    }

    private List<String> findCustomerId(String customerKey, boolean lockForUpdate) {
        String sql = "SELECT customer_id FROM customer_identity_registry WHERE customer_key = ?"
                + (lockForUpdate ? " FOR UPDATE" : "");
        return jdbcTemplate.query(sql, (rs, rowNum) -> rs.getString("customer_id"), customerKey);
    }
}
