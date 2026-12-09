package nmk_backend.service;

import org.junit.jupiter.api.Test;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class PosInvoiceNumberServiceTest {

    @Test
    void allocatesInvoiceNumberInIndianFinancialYear() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(jdbc.update(startsWith("INSERT INTO"), anyString())).thenReturn(1);
        when(jdbc.update(startsWith("UPDATE pos_invoice_sequences"), anyString())).thenReturn(1);
        when(jdbc.queryForObject(startsWith("SELECT last_number"), eq(Long.class), anyString())).thenReturn(42L);
        var service = new PosInvoiceNumberService(
                jdbc,
                "Asia/Kolkata",
                Clock.fixed(Instant.parse("2027-03-31T12:00:00Z"), ZoneOffset.UTC)
        );

        assertEquals("NMK/2026-27/000042", service.nextInvoiceNumber());
        verify(jdbc).update(
                "INSERT INTO pos_invoice_sequences(financial_year, last_number) VALUES (?, 0)",
                "2026-27"
        );
        verify(jdbc).update(
                "UPDATE pos_invoice_sequences SET last_number = last_number + 1 WHERE financial_year = ?",
                "2026-27"
        );
    }

    @Test
    void startsNewFinancialYearOnFirstAprilInBusinessTimeZone() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(jdbc.update(startsWith("INSERT INTO"), anyString())).thenReturn(1);
        when(jdbc.update(startsWith("UPDATE pos_invoice_sequences"), anyString())).thenReturn(1);
        when(jdbc.queryForObject(startsWith("SELECT last_number"), eq(Long.class), anyString())).thenReturn(1L);
        var service = new PosInvoiceNumberService(
                jdbc,
                "Asia/Kolkata",
                Clock.fixed(Instant.parse("2027-03-31T19:00:00Z"), ZoneOffset.UTC)
        );

        assertEquals("NMK/2027-28/000001", service.nextInvoiceNumber());
        verify(jdbc).update(startsWith("INSERT INTO"), eq("2027-28"));
        verify(jdbc).update(startsWith("UPDATE pos_invoice_sequences"), eq("2027-28"));
    }

    @Test
    void continuesSequenceWhenFinancialYearRowAlreadyExists() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(jdbc.update(startsWith("INSERT INTO"), anyString()))
                .thenThrow(new DuplicateKeyException("already exists"));
        when(jdbc.update(startsWith("UPDATE pos_invoice_sequences"), anyString())).thenReturn(1);
        when(jdbc.queryForObject(startsWith("SELECT last_number"), eq(Long.class), anyString())).thenReturn(43L);
        var service = new PosInvoiceNumberService(
                jdbc,
                "Asia/Kolkata",
                Clock.fixed(Instant.parse("2027-03-31T12:00:00Z"), ZoneOffset.UTC)
        );

        assertEquals("NMK/2026-27/000043", service.nextInvoiceNumber());
    }

    @Test
    void failsClosedWhenSequenceRowCannotBeUpdated() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(jdbc.update(startsWith("INSERT INTO"), anyString())).thenReturn(1);
        when(jdbc.update(startsWith("UPDATE pos_invoice_sequences"), anyString())).thenReturn(0);
        var service = new PosInvoiceNumberService(
                jdbc,
                "Asia/Kolkata",
                Clock.fixed(Instant.parse("2027-03-31T12:00:00Z"), ZoneOffset.UTC)
        );

        assertThrows(IllegalStateException.class, service::nextInvoiceNumber);
    }
}
