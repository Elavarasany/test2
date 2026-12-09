package nmk_backend.service;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class PosInvoiceNumberServiceTest {

    @Test
    void allocatesInvoiceNumberInIndianFinancialYear() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class)).thenReturn(42L);
        var service = new PosInvoiceNumberService(
                jdbc,
                "Asia/Kolkata",
                Clock.fixed(Instant.parse("2027-03-31T12:00:00Z"), ZoneOffset.UTC)
        );

        assertEquals("NMK/2026-27/000042", service.nextInvoiceNumber());
        verify(jdbc).update(
                "INSERT IGNORE INTO pos_invoice_sequences(financial_year, last_number) VALUES (?, 0)",
                "2026-27"
        );
        verify(jdbc).update(
                "UPDATE pos_invoice_sequences SET last_number = LAST_INSERT_ID(last_number + 1) WHERE financial_year = ?",
                "2026-27"
        );
    }

    @Test
    void startsNewFinancialYearOnFirstAprilInBusinessTimeZone() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class)).thenReturn(1L);
        var service = new PosInvoiceNumberService(
                jdbc,
                "Asia/Kolkata",
                Clock.fixed(Instant.parse("2027-03-31T19:00:00Z"), ZoneOffset.UTC)
        );

        assertEquals("NMK/2027-28/000001", service.nextInvoiceNumber());
        verify(jdbc).update(anyString(), eq("2027-28"));
    }

    @Test
    void failsClosedWhenDatabaseDoesNotReturnAllocatedSequence() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class)).thenReturn(null);
        var service = new PosInvoiceNumberService(
                jdbc,
                "Asia/Kolkata",
                Clock.fixed(Instant.parse("2027-03-31T12:00:00Z"), ZoneOffset.UTC)
        );

        org.junit.jupiter.api.Assertions.assertThrows(
                IllegalStateException.class, service::nextInvoiceNumber
        );
    }
}
