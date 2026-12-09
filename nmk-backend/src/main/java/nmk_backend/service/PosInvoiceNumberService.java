package nmk_backend.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Locale;

@Service
public class PosInvoiceNumberService {

    private final JdbcTemplate jdbcTemplate;
    private final Clock clock;
    private final ZoneId businessZone;

    @Autowired
    public PosInvoiceNumberService(
            JdbcTemplate jdbcTemplate,
            @Value("${app.business.time-zone:Asia/Kolkata}") String businessTimeZone
    ) {
        this(jdbcTemplate, businessTimeZone, Clock.systemUTC());
    }

    PosInvoiceNumberService(JdbcTemplate jdbcTemplate, String businessTimeZone, Clock clock) {
        this.jdbcTemplate = jdbcTemplate;
        this.clock = clock;
        try {
            this.businessZone = ZoneId.of(businessTimeZone);
        } catch (Exception invalidZone) {
            throw new IllegalArgumentException("app.business.time-zone must be a valid time-zone ID", invalidZone);
        }
    }

    /**
     * Allocates a unique, monotonically increasing invoice number within the
     * Indian April-to-March financial year. The row update is atomic in MySQL;
     * callers must invoke this inside the sale transaction.
     */
    public String nextInvoiceNumber() {
        LocalDate businessDate = LocalDate.now(clock.withZone(businessZone));
        int financialYearStart = businessDate.getMonthValue() >= 4
                ? businessDate.getYear() : businessDate.getYear() - 1;
        String financialYear = String.format(
                Locale.ROOT, "%d-%02d", financialYearStart, (financialYearStart + 1) % 100
        );

        jdbcTemplate.update(
                "INSERT IGNORE INTO pos_invoice_sequences(financial_year, last_number) VALUES (?, 0)",
                financialYear
        );
        jdbcTemplate.update(
                "UPDATE pos_invoice_sequences SET last_number = LAST_INSERT_ID(last_number + 1) WHERE financial_year = ?",
                financialYear
        );
        Long sequence = jdbcTemplate.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
        if (sequence == null || sequence <= 0) {
            throw new IllegalStateException("Unable to allocate the next POS invoice number");
        }
        return String.format(Locale.ROOT, "NMK/%s/%06d", financialYear, sequence);
    }
}
