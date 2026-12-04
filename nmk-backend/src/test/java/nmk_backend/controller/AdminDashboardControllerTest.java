package nmk_backend.controller;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.http.HttpStatus;

import java.math.BigDecimal;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class AdminDashboardControllerTest {

    private final NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
    private final AdminDashboardController controller = new AdminDashboardController(jdbc);

    @Test
    void rejectsMalformedDateWithoutQueryingDatabase() {
        var response = controller.getSummary("04-12-2026", null, 5);

        assertEquals(HttpStatus.BAD_REQUEST, response.getStatusCode());
        verifyNoInteractions(jdbc);
    }

    @Test
    void rejectsReversedDateRangeWithoutQueryingDatabase() {
        var response = controller.getSummary("2026-12-05", "2026-12-04", 5);

        assertEquals(HttpStatus.BAD_REQUEST, response.getStatusCode());
        verifyNoInteractions(jdbc);
    }


    @Test
    void rejectsOutOfRangeLowStockThresholdWithoutQueryingDatabase() {
        var response = controller.getSummary(null, null, 0);

        assertEquals(HttpStatus.BAD_REQUEST, response.getStatusCode());
        verifyNoInteractions(jdbc);
    }

    @Test
    void returnsDatabaseAggregatesRatherThanPageCounts() {
        when(jdbc.queryForMap(anyString(), any(MapSqlParameterSource.class)))
                .thenReturn(Map.of("totalOrders", 137L, "paidOrders", 101L, "revenue", new BigDecimal("125499.50")))
                .thenReturn(Map.of("totalAppointments", 62L, "todayAppointments", 3L,
                        "upcomingAppointments", 12L, "pastAppointments", 41L));
        when(jdbc.queryForObject(anyString(), any(MapSqlParameterSource.class), eq(Number.class)))
                .thenReturn(84L)
                .thenReturn(7L);

        var response = controller.getSummary("2026-12-01", "2026-12-04", 5);

        assertEquals(HttpStatus.OK, response.getStatusCode());
        Map<?, ?> body = assertInstanceOf(Map.class, response.getBody());
        assertEquals(84L, body.get("totalProducts"));
        assertEquals(7L, body.get("lowStock"));
        assertEquals(137L, body.get("totalOrders"));
        assertEquals(101L, body.get("paidOrders"));
        assertEquals(new BigDecimal("125499.50"), body.get("revenue"));
        assertEquals(62L, body.get("totalAppointments"));
        verify(jdbc, times(2)).queryForMap(anyString(), any(MapSqlParameterSource.class));
        verify(jdbc, times(2)).queryForObject(anyString(), any(MapSqlParameterSource.class), eq(Number.class));
    }
}
