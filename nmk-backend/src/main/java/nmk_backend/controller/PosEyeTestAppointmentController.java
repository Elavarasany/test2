package nmk_backend.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import nmk_backend.service.AdminLocationAccessService;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.sql.PreparedStatement;
import java.sql.Statement;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.*;

@RestController
@RequestMapping("/api/admin/pos/eye-test-appointments")
public class PosEyeTestAppointmentController {
    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final AdminLocationAccessService locationAccess;

    public PosEyeTestAppointmentController(JdbcTemplate jdbc, ObjectMapper mapper,
                                           AdminLocationAccessService locationAccess) {
        this.jdbc = jdbc;
        this.mapper = mapper;
        this.locationAccess = locationAccess;
    }

    @PostMapping
    public ResponseEntity<?> create(@RequestBody Map<String, Object> body, Authentication auth) {
        try {
            String name = requiredText(body.get("customerName"), "Customer name", 150);
            String phone = normalizePhone(String.valueOf(body.getOrDefault("phone", "")));
            Long locationId = positiveLong(body.get("locationId"), "A valid POS location is required.");
            assertLocation(auth, locationId);
            String type = upper(body.get("appointmentType"));
            if (!Set.of("WALK_IN", "SCHEDULED").contains(type))
                throw new IllegalArgumentException("Appointment type must be WALK_IN or SCHEDULED.");
            LocalDate date = body.get("appointmentDate") == null || String.valueOf(body.get("appointmentDate")).isBlank()
                    ? (type.equals("WALK_IN") ? LocalDate.now() : null)
                    : LocalDate.parse(String.valueOf(body.get("appointmentDate")));
            if (date == null) throw new IllegalArgumentException("Choose an appointment date.");
            java.time.ZoneId businessZone = java.time.ZoneId.of("Asia/Kolkata");
            LocalDate today = LocalDate.now(businessZone);
            if (date.isBefore(today)) throw new IllegalArgumentException("Appointment date cannot be in the past.");
            if (type.equals("WALK_IN") && !date.equals(today))
                throw new IllegalArgumentException("A walk-in eye test must use today's date.");
            LocalTime time = body.get("appointmentTime") == null || String.valueOf(body.get("appointmentTime")).isBlank()
                    ? (type.equals("WALK_IN") ? LocalTime.now(businessZone).withSecond(0).withNano(0) : null)
                    : LocalTime.parse(String.valueOf(body.get("appointmentTime")));
            if (type.equals("SCHEDULED") && time == null)
                throw new IllegalArgumentException("Choose an appointment time for a scheduled visit.");
            if (type.equals("SCHEDULED") && date.equals(today) && !time.isAfter(LocalTime.now(businessZone)))
                throw new IllegalArgumentException("Choose a future time for today's appointment.");
            Integer age = optionalAge(body.get("age"));
            String examiner = optionalText(body.get("examiner"), 150, "Examiner");
            String remarks = optionalText(body.get("remarks"), 2000, "Remarks");
            String readings = normalizeReadings(body.get("powerReadings"));
            if (type.equals("WALK_IN") && !hasFinalPower(readings))
                throw new IllegalArgumentException("A walk-in eye test must include at least one Final Power SPH value.");
            String status = type.equals("WALK_IN") ? "CHECKED_IN" : "BOOKED";
            KeyHolder key = new GeneratedKeyHolder();
            final String savedReadings = readings;
            jdbc.update(connection -> {
                PreparedStatement ps = connection.prepareStatement("""
                    INSERT INTO pos_eye_test_appointments
                    (location_id, customer_name, phone_normalized, age, appointment_type,
                     appointment_date, appointment_time, status, examiner, power_readings,
                     remarks, created_by)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """, Statement.RETURN_GENERATED_KEYS);
                ps.setLong(1, locationId); ps.setString(2, name); ps.setString(3, phone);
                if (age == null) ps.setNull(4, java.sql.Types.INTEGER); else ps.setInt(4, age);
                ps.setString(5, type); ps.setObject(6, date);
                if (time == null) ps.setNull(7, java.sql.Types.TIME); else ps.setObject(7, time);
                ps.setString(8, status); ps.setString(9, examiner); ps.setString(10, savedReadings);
                ps.setString(11, remarks); ps.setString(12, auth.getName());
                return ps;
            }, key);
            Number id = key.getKey();
            Map<String, Object> saved = getOne(id.longValue(), auth);
            if (!readingsMatch(readings, saved.get("powerReadings"))
                    || !name.equals(saved.get("customer_name"))
                    || !phone.equals(saved.get("phone"))
                    || !Objects.equals(age, saved.get("age"))
                    || !type.equals(saved.get("appointment_type"))
                    || !date.toString().equals(String.valueOf(saved.get("appointment_date")))) {
                return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                        .body(Map.of("message", "The appointment was created but its saved visitor details and power readings could not be confirmed from storage."));
            }
            return ResponseEntity.status(HttpStatus.CREATED).body(saved);
        } catch (IllegalArgumentException | java.time.DateTimeException ex) {
            return ResponseEntity.badRequest().body(Map.of("message", ex.getMessage()));
        }
    }

    @GetMapping
    public ResponseEntity<?> history(
            @RequestParam(required = false) String phone,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "50") int size,
            Authentication auth
    ) {
        try {
            List<Long> locations = accessibleLocations(auth);
            if (locations.isEmpty()) {
                if (phone != null && !phone.isBlank()) return ResponseEntity.ok(List.of());
                return ResponseEntity.ok(new org.springframework.data.domain.PageImpl<>(List.of(),
                        org.springframework.data.domain.PageRequest.of(Math.max(0, page), Math.max(1, Math.min(size, 100))), 0));
            }
            String marks = String.join(",", Collections.nCopies(locations.size(), "?"));
            List<Object> args = new ArrayList<>();
            String where = " WHERE location_id IN (" + marks + ")";
            args.addAll(locations);
            if (phone != null && !phone.isBlank()) {
                String normalized = normalizePhone(phone);
                where += " AND phone_normalized = ?";
                args.add(normalized);
                List<Map<String, Object>> rows = jdbc.queryForList(
                        "SELECT * FROM pos_eye_test_appointments" + where
                                + " ORDER BY appointment_date DESC, appointment_time DESC, id DESC", args.toArray());
                return ResponseEntity.ok(rows.stream().map(this::serializeRow).toList());
            }
            if (page < 0 || size < 1 || size > 100)
                return ResponseEntity.badRequest().body(Map.of("message", "Page must be non-negative and size must be between 1 and 100."));
            Long total = jdbc.queryForObject("SELECT COUNT(*) FROM pos_eye_test_appointments" + where, Long.class, args.toArray());
            List<Object> pageArgs = new ArrayList<>(args);
            pageArgs.add(size);
            pageArgs.add((long) page * size);
            List<Map<String, Object>> rows = jdbc.queryForList(
                    "SELECT * FROM pos_eye_test_appointments" + where
                            + " ORDER BY appointment_date DESC, appointment_time DESC, id DESC LIMIT ? OFFSET ?",
                    pageArgs.toArray());
            List<Map<String, Object>> content = rows.stream().map(this::serializeRow).toList();
            return ResponseEntity.ok(new org.springframework.data.domain.PageImpl<>(content,
                    org.springframework.data.domain.PageRequest.of(page, size), total == null ? 0 : total));
        } catch (IllegalArgumentException ex) {
            return ResponseEntity.badRequest().body(Map.of("message", ex.getMessage()));
        }
    }

    @PutMapping("/{id}")
    public ResponseEntity<?> update(@PathVariable Long id, @RequestBody Map<String, Object> body, Authentication auth) {
        try {
            Map<String, Object> existing = jdbc.queryForMap(
                    "SELECT * FROM pos_eye_test_appointments WHERE id = ?", id);
            Long locationId = ((Number) existing.get("location_id")).longValue();
            assertLocation(auth, locationId);

            String name = requiredText(body.getOrDefault("customerName", existing.get("customer_name")),
                    "Customer name", 150);
            String phone = normalizePhone(String.valueOf(
                    body.getOrDefault("phone", existing.get("phone_normalized"))));
            Integer age = optionalAge(body.containsKey("age") ? body.get("age") : existing.get("age"));
            String type = upper(body.getOrDefault("appointmentType", existing.get("appointment_type")));
            if (!Set.of("WALK_IN", "SCHEDULED").contains(type))
                throw new IllegalArgumentException("Appointment type must be WALK_IN or SCHEDULED.");

            LocalDate date = body.containsKey("appointmentDate")
                    ? LocalDate.parse(String.valueOf(body.get("appointmentDate")))
                    : ((java.sql.Date) existing.get("appointment_date")).toLocalDate();
            LocalTime time;
            Object rawTime = body.containsKey("appointmentTime")
                    ? body.get("appointmentTime") : existing.get("appointment_time");
            if (rawTime == null || String.valueOf(rawTime).isBlank()) time = null;
            else if (rawTime instanceof java.sql.Time sqlTime) time = sqlTime.toLocalTime();
            else time = LocalTime.parse(String.valueOf(rawTime));

            java.time.ZoneId businessZone = java.time.ZoneId.of("Asia/Kolkata");
            LocalDate today = LocalDate.now(businessZone);
            LocalDate previousDate = ((java.sql.Date) existing.get("appointment_date")).toLocalDate();
            String previousType = String.valueOf(existing.get("appointment_type"));
            boolean scheduleChanged = !date.equals(previousDate) || !type.equals(previousType)
                    || !Objects.equals(time, existing.get("appointment_time") instanceof java.sql.Time sqlTime
                    ? sqlTime.toLocalTime() : null);
            if (scheduleChanged && date.isBefore(today))
                throw new IllegalArgumentException("Appointment date cannot be in the past.");
            if (type.equals("WALK_IN") && scheduleChanged && !date.equals(today))
                throw new IllegalArgumentException("A walk-in eye test must use today's date.");
            if (type.equals("SCHEDULED") && time == null)
                throw new IllegalArgumentException("Choose an appointment time for a scheduled appointment.");
            if (type.equals("SCHEDULED") && scheduleChanged && date.equals(today)
                    && !time.isAfter(LocalTime.now(businessZone)))
                throw new IllegalArgumentException("Choose a future time for today's appointment.");
            if (type.equals("WALK_IN")) time = time == null
                    ? LocalTime.now(businessZone).withSecond(0).withNano(0) : time;

            String examiner = body.containsKey("examiner")
                    ? optionalText(body.get("examiner"), 150, "Examiner")
                    : (existing.get("examiner") == null ? null : String.valueOf(existing.get("examiner")));
            String remarks = body.containsKey("remarks")
                    ? optionalText(body.get("remarks"), 2000, "Remarks")
                    : (existing.get("remarks") == null ? null : String.valueOf(existing.get("remarks")));
            String readings = body.containsKey("powerReadings")
                    ? normalizeReadings(body.get("powerReadings"))
                    : normalizeReadings(existing.get("power_readings"));
            if (type.equals("WALK_IN") && !hasFinalPower(readings))
                throw new IllegalArgumentException("A walk-in eye test must include at least one Final Power SPH value.");

            String status = body.get("status") == null
                    ? String.valueOf(existing.get("status")) : upper(body.get("status"));
            if (!Set.of("BOOKED", "CHECKED_IN", "COMPLETED", "CANCELLED", "NO_SHOW").contains(status))
                throw new IllegalArgumentException("Invalid appointment status.");

            int updated = jdbc.update("""
                    UPDATE pos_eye_test_appointments
                    SET customer_name = ?, phone_normalized = ?, age = ?, appointment_type = ?,
                        appointment_date = ?, appointment_time = ?, power_readings = ?,
                        examiner = ?, remarks = ?, status = ?
                    WHERE id = ?
                    """, name, phone, age, type, date, time, readings, examiner, remarks, status, id);
            if (updated != 1) throw new IllegalStateException("The appointment could not be updated.");

            Map<String, Object> saved = getOne(id, auth);
            if (!readingsMatch(readings, saved.get("powerReadings")))
                throw new IllegalStateException("The appointment update did not persist the submitted power readings. Please refresh and try again.");
            if (!name.equals(saved.get("customer_name")) || !phone.equals(saved.get("phone"))
                    || !Objects.equals(age, saved.get("age"))
                    || !type.equals(saved.get("appointment_type"))
                    || !date.toString().equals(String.valueOf(saved.get("appointment_date"))))
                throw new IllegalStateException("The appointment details could not be confirmed after saving. Please refresh and try again.");
            return ResponseEntity.ok(saved);
        } catch (org.springframework.dao.EmptyResultDataAccessException ex) {
            return ResponseEntity.notFound().build();
        } catch (IllegalArgumentException | java.time.DateTimeException ex) {
            return ResponseEntity.badRequest().body(Map.of("message", ex.getMessage()));
        }
    }

    private boolean readingsMatch(String expectedJson, Object actualReadings) {
        try {
            JsonNode expected = expectedJson == null ? null : mapper.readTree(expectedJson);
            JsonNode actual = actualReadings == null ? null : mapper.valueToTree(actualReadings);
            return Objects.equals(expected, actual);
        } catch (Exception ex) {
            return false;
        }
    }

    private Map<String,Object> getOne(long id, Authentication auth) {
        Map<String,Object> row = jdbc.queryForMap("SELECT * FROM pos_eye_test_appointments WHERE id = ?", id);
        assertLocation(auth, ((Number) row.get("location_id")).longValue());
        return serializeRow(row);
    }

    private Map<String,Object> serializeRow(Map<String,Object> row) {
        Map<String,Object> result = new LinkedHashMap<>(row);
        Object raw = row.get("power_readings");
        if (raw instanceof String json && !json.isBlank()) {
            try { result.put("powerReadings", mapper.readTree(json)); }
            catch (Exception ignored) { result.put("powerReadings", null); }
        } else result.put("powerReadings", null);
        result.remove("power_readings"); result.remove("phone_normalized");
        result.remove("created_by"); result.remove("location_id");
        result.put("phone", row.get("phone_normalized"));
        return result;
    }

    private boolean hasFinalPower(String readings) {
        if (readings == null || readings.isBlank()) return false;
        try {
            JsonNode finalPower = mapper.readTree(readings).path("finalPower");
            return !text(finalPower.path("right").path("sph")).isBlank()
                    || !text(finalPower.path("left").path("sph")).isBlank();
        } catch (Exception ex) { return false; }
    }

    private String normalizeReadings(Object raw) {
        if (raw == null || String.valueOf(raw).isBlank()) return null;
        try {
            JsonNode root = raw instanceof String s ? mapper.readTree(s) : mapper.valueToTree(raw);
            for (String section : List.of("oldPower", "arPower", "finalPower")) {
                JsonNode reading = root.path(section);
                if (reading.isMissingNode() || reading.isNull()) continue;
                for (String eye : List.of("right", "left")) {
                    JsonNode row = reading.path(eye);
                    if (row.isMissingNode() || row.isNull()) continue;
                    validateQuarter(row.path("sph"), new BigDecimal("-20"), new BigDecimal("20"), "SPH");
                    validateQuarter(row.path("cyl"), new BigDecimal("-6"), BigDecimal.ZERO, "CYL");
                    validateAdd(row.path("add"));
                    String cyl = text(row.path("cyl")), axis = text(row.path("axis"));
                    if (cyl.isBlank() != axis.isBlank()) throw new IllegalArgumentException("CYL and Axis must both be entered or both left empty.");
                    if (!axis.isBlank()) {
                        int value = Integer.parseInt(axis);
                        if (value < 0 || value > 180) throw new IllegalArgumentException("Axis must be between 0 and 180.");
                    }
                }
            }
            return mapper.writeValueAsString(root);
        } catch (IllegalArgumentException ex) { throw ex; }
        catch (Exception ex) { throw new IllegalArgumentException("Power readings must be valid JSON."); }
    }

    private void validateAdd(JsonNode node) {
        String value = text(node);
        if (value.isBlank()) return;
        BigDecimal number = new BigDecimal(value);
        if (number.compareTo(BigDecimal.ZERO) != 0
                && (number.compareTo(new BigDecimal("0.75")) < 0
                || number.compareTo(new BigDecimal("3.50")) > 0
                || number.multiply(new BigDecimal("4")).stripTrailingZeros().scale() > 0)) {
            throw new IllegalArgumentException("ADD must be 0.00 or between +0.75 and +3.50 in 0.25 steps.");
        }
    }

    private void validateQuarter(JsonNode node, BigDecimal min, BigDecimal max, String label) {
        String value = text(node); if (value.isBlank()) return;
        BigDecimal n = new BigDecimal(value);
        if (n.compareTo(min) < 0 || n.compareTo(max) > 0 || n.multiply(new BigDecimal("4")).stripTrailingZeros().scale() > 0)
            throw new IllegalArgumentException(label + " must be within " + min + " to " + max + " in 0.25 steps.");
    }
    private String text(JsonNode n) { return n == null || n.isMissingNode() || n.isNull() ? "" : n.asText("").trim(); }
    private String requiredText(Object raw, String label, int max) {
        String v = raw == null ? "" : String.valueOf(raw).trim();
        if (v.isBlank() || v.length() > max) throw new IllegalArgumentException(label + " is required and must be " + max + " characters or fewer.");
        return v;
    }
    private String optionalText(Object raw, int max, String label) {
        String v = raw == null ? "" : String.valueOf(raw).trim();
        if (v.length() > max) throw new IllegalArgumentException(label + " must be " + max + " characters or fewer.");
        return v.isBlank() ? null : v;
    }
    private Integer optionalAge(Object raw) {
        if (raw == null || String.valueOf(raw).isBlank()) return null;
        int age = Integer.parseInt(String.valueOf(raw));
        if (age < 1 || age > 120) throw new IllegalArgumentException("Age must be between 1 and 120.");
        return age;
    }
    private String normalizePhone(String raw) {
        String digits = raw == null ? "" : raw.replaceAll("[^0-9]", "");
        if (digits.length() == 12 && digits.startsWith("91")) digits = digits.substring(2);
        if (!digits.matches("[6-9][0-9]{9}")) throw new IllegalArgumentException("Enter a valid 10-digit Indian mobile number.");
        return digits;
    }
    private Long positiveLong(Object raw, String message) {
        try { long value = Long.parseLong(String.valueOf(raw)); if (value > 0) return value; }
        catch (Exception ignored) { }
        throw new IllegalArgumentException(message);
    }
    private String upper(Object value) { return value == null ? "" : String.valueOf(value).trim().toUpperCase(Locale.ROOT); }
    private List<Long> accessibleLocations(Authentication auth) {
        String role = auth.getAuthorities().stream().map(a -> a.getAuthority()).filter(a -> a.startsWith("ROLE_"))
                .map(a -> a.substring(5)).findFirst().orElse("");
        return locationAccess.getAccessibleLocationIds(auth.getName(), role);
    }
    private void assertLocation(Authentication auth, Long locationId) {
        String role = auth.getAuthorities().stream().map(a -> a.getAuthority()).filter(a -> a.startsWith("ROLE_"))
                .map(a -> a.substring(5)).findFirst().orElse("");
        locationAccess.assertCanAccess(auth.getName(), role, locationId);
    }
}
