package nmk_backend.controller;

import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Aggregate metrics for the Online Store dashboard.
 *
 * The dashboard must not calculate business totals from a bounded page of
 * orders, appointments or products. These queries return database aggregates
 * and use the same persisted order/payment and inventory-balance sources as
 * the operational workflows.
 */
@RestController
@RequestMapping("/api/admin/dashboard")
public class AdminDashboardController {

    private static final ZoneId BUSINESS_ZONE = ZoneId.of("Asia/Kolkata");

    private final NamedParameterJdbcTemplate jdbc;

    public AdminDashboardController(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @GetMapping("/summary")
    public ResponseEntity<?> getSummary(
            @RequestParam(required = false) String startDate,
            @RequestParam(required = false) String endDate,
            @RequestParam(defaultValue = "5") int lowStockThreshold
    ) {
        LocalDate start;
        LocalDate end;
        try {
            start = parseDate(startDate);
            end = parseDate(endDate);
        } catch (RuntimeException invalid) {
            return ResponseEntity.badRequest().body(Map.of(
                    "message", "Dates must use YYYY-MM-DD format."
            ));
        }

        if (lowStockThreshold < 1 || lowStockThreshold > 500) {
            return ResponseEntity.badRequest().body(Map.of(
                    "message", "Low-stock threshold must be between 1 and 500."
            ));
        }

        if (start != null && end != null && end.isBefore(start)) {
            return ResponseEntity.badRequest().body(Map.of(
                    "message", "End date must be on or after the start date."
            ));
        }

        LocalDate today = LocalDate.now(BUSINESS_ZONE);
        MapSqlParameterSource parameters = new MapSqlParameterSource()
                .addValue("today", today);

        String orderWhere = dateWhere("order_date", "orderStart", "orderEnd", start, end, parameters);
        String appointmentWhere = dateWhereLocalDate("appointment_date", "appointmentStart", "appointmentEnd", start, end, parameters);

        Map<String, Object> orderStats = jdbc.queryForMap("""
                SELECT COUNT(*) AS totalOrders,
                       COALESCE(SUM(CASE WHEN UPPER(COALESCE(payment_status, '')) = 'PAID'
                                         THEN 1 ELSE 0 END), 0) AS paidOrders,
                       COALESCE(SUM(CASE WHEN UPPER(COALESCE(payment_status, '')) = 'PAID'
                                         THEN COALESCE(total_amount, 0) ELSE 0 END), 0) AS revenue
                FROM customer_orders
                """ + orderWhere, parameters);

        Map<String, Object> appointmentStats = jdbc.queryForMap("""
                SELECT COUNT(*) AS totalAppointments,
                       COALESCE(SUM(CASE WHEN appointment_date = :today
                                              AND UPPER(COALESCE(status, '')) <> 'CANCELLED'
                                         THEN 1 ELSE 0 END), 0) AS todayAppointments,
                       COALESCE(SUM(CASE WHEN appointment_date > :today
                                              AND UPPER(COALESCE(status, '')) <> 'CANCELLED'
                                         THEN 1 ELSE 0 END), 0) AS upcomingAppointments,
                       COALESCE(SUM(CASE WHEN appointment_date < :today
                                              AND UPPER(COALESCE(status, '')) <> 'CANCELLED'
                                         THEN 1 ELSE 0 END), 0) AS pastAppointments
                FROM appointments
                """ + appointmentWhere, parameters);

        Number totalProducts = jdbc.queryForObject("""
                SELECT COUNT(*)
                FROM products
                WHERE active = TRUE AND archived_at IS NULL
                """, new MapSqlParameterSource(), Number.class);

        Number lowStockProducts = jdbc.queryForObject("""
                SELECT COUNT(DISTINCT pv.product_id)
                FROM inventory_balances ib
                JOIN inventory_locations il ON il.id = ib.location_id AND il.active = TRUE
                JOIN product_variants pv ON pv.id = ib.variant_id
                JOIN products p ON p.id = pv.product_id AND p.active = TRUE AND p.archived_at IS NULL
                WHERE pv.active = TRUE
                  AND (ib.on_hand_quantity - ib.reserved_quantity) <= :lowStockThreshold
                """, new MapSqlParameterSource("lowStockThreshold", lowStockThreshold), Number.class);

        Map<String, Object> response = new LinkedHashMap<>();
        response.put("totalProducts", number(totalProducts));
        response.put("lowStock", number(lowStockProducts));
        response.put("lowStockThreshold", lowStockThreshold);
        response.put("totalOrders", number(orderStats.get("totalOrders")));
        response.put("paidOrders", number(orderStats.get("paidOrders")));
        response.put("revenue", decimal(orderStats.get("revenue")));
        response.put("totalAppointments", number(appointmentStats.get("totalAppointments")));
        response.put("todayAppointments", number(appointmentStats.get("todayAppointments")));
        response.put("upcomingAppointments", number(appointmentStats.get("upcomingAppointments")));
        response.put("pastAppointments", number(appointmentStats.get("pastAppointments")));
        response.put("businessDate", today.toString());
        response.put("startDate", start == null ? null : start.toString());
        response.put("endDate", end == null ? null : end.toString());
        return ResponseEntity.ok(response);
    }

    private static LocalDate parseDate(String value) {
        return value == null || value.isBlank() ? null : LocalDate.parse(value.trim());
    }

    private static String dateWhereLocalDate(
            String column,
            String startParameter,
            String endParameter,
            LocalDate start,
            LocalDate end,
            MapSqlParameterSource parameters
    ) {
        StringBuilder where = new StringBuilder(" WHERE 1 = 1");
        if (start != null) {
            where.append(" AND ").append(column).append(" >= :").append(startParameter);
            parameters.addValue(startParameter, start);
        }
        if (end != null) {
            where.append(" AND ").append(column).append(" < :").append(endParameter);
            parameters.addValue(endParameter, end.plusDays(1));
        }
        return where.toString();
    }

    private static String dateWhere(
            String column,
            String startParameter,
            String endParameter,
            LocalDate start,
            LocalDate end,
            MapSqlParameterSource parameters
    ) {
        StringBuilder where = new StringBuilder(" WHERE 1 = 1");
        if (start != null) {
            where.append(" AND ").append(column).append(" >= :").append(startParameter);
            parameters.addValue(startParameter, start.atStartOfDay());
        }
        if (end != null) {
            where.append(" AND ").append(column).append(" < :").append(endParameter);
            parameters.addValue(endParameter, end.plusDays(1).atStartOfDay());
        }
        return where.toString();
    }

    private static long number(Object value) {
        return value instanceof Number number ? number.longValue() : 0L;
    }

    private static BigDecimal decimal(Object value) {
        if (value instanceof BigDecimal amount) return amount;
        if (value instanceof Number number) return BigDecimal.valueOf(number.doubleValue());
        return BigDecimal.ZERO;
    }
}
