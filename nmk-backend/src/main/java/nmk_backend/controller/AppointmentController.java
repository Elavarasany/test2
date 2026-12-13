
package nmk_backend.controller;

import org.springframework.http.HttpStatus;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.dao.EmptyResultDataAccessException;
import java.util.Map;

import nmk_backend.entity.Appointment;
import nmk_backend.dto.AppointmentResponse;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import nmk_backend.dto.AppointmentStatusRequest;
import nmk_backend.repository.AppointmentRepository;

import org.springframework.http.ResponseEntity;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.*;
import jakarta.validation.Valid;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Set;
import nmk_backend.service.AdminActionAuthorizationService;
import nmk_backend.service.AppointmentWhatsAppService;
import org.springframework.security.core.Authentication;
import org.springframework.context.ApplicationEventPublisher;
import nmk_backend.service.AdminNotificationEvent;

@RestController
@RequestMapping("/api/appointments")
public class AppointmentController {
    @Autowired
    private ApplicationEventPublisher applicationEventPublisher;

    private final AdminActionAuthorizationService authorizationService;

    private final AppointmentRepository appointmentRepository;
    private final ZoneId businessZone;
    private final Clock clock;
    private final JdbcTemplate jdbcTemplate;
    private final AppointmentWhatsAppService appointmentWhatsAppService;

    @Autowired
    public AppointmentController(
            AppointmentRepository appointmentRepository,
            AdminActionAuthorizationService authorizationService,
            JdbcTemplate jdbcTemplate,
            AppointmentWhatsAppService appointmentWhatsAppService,
            @Value("${app.business.time-zone:Asia/Kolkata}") String businessTimeZone
    ) {
        this(appointmentRepository, authorizationService, jdbcTemplate, appointmentWhatsAppService,
                businessTimeZone, Clock.system(ZoneId.of(businessTimeZone)));
    }

    AppointmentController(
            AppointmentRepository appointmentRepository,
            AdminActionAuthorizationService authorizationService,
            JdbcTemplate jdbcTemplate,
            AppointmentWhatsAppService appointmentWhatsAppService,
            String businessTimeZone,
            Clock clock
    ) {
        this.appointmentRepository = appointmentRepository;
        this.authorizationService = authorizationService;
        this.jdbcTemplate = jdbcTemplate;
        this.appointmentWhatsAppService = appointmentWhatsAppService;
        this.businessZone = ZoneId.of(businessTimeZone);
        this.clock = clock.withZone(this.businessZone);
    }
    AppointmentController(
            AppointmentRepository appointmentRepository,
            AdminActionAuthorizationService authorizationService,
            JdbcTemplate jdbcTemplate,
            String businessTimeZone,
            Clock clock
    ) {
        this(appointmentRepository, authorizationService, jdbcTemplate, null, businessTimeZone, clock);
    }

    // Customer: Book an appointment
    @PostMapping
    @Transactional
    public ResponseEntity<?> bookAppointment(
            @Valid @RequestBody Appointment appointment) {

        if (appointment.getCustomerName() == null ||
                appointment.getCustomerName().isBlank() ||
                appointment.getPhone() == null ||
                appointment.getPhone().isBlank() ||
                appointment.getAppointmentDate() == null ||
                appointment.getAppointmentTime() == null) {

            return ResponseEntity.badRequest()
                    .body(Map.of("message", "Please provide all required details."));
        }

        if (appointment.getAppointmentDate().isBefore(LocalDate.now(clock))) {
            return ResponseEntity.badRequest()
                    .body(Map.of("message", "Appointment date cannot be in the past."));
        }

        LocalTime time = appointment.getAppointmentTime();
        if (appointment.getAppointmentDate().equals(LocalDate.now(clock))
                && !time.isAfter(LocalTime.now(clock))) {
            return ResponseEntity.badRequest().body(Map.of(
                    "message", "Appointment time has already passed. Please choose a future slot."
            ));
        }

        Set<LocalTime> allowedSlots = Set.of(
                LocalTime.of(9, 0),
                LocalTime.of(12, 0),
                LocalTime.of(15, 0)
        );

        if (!allowedSlots.contains(time)) {
            return ResponseEntity.badRequest()
                    .body(Map.of(
                            "message",
                            "Choose one of the available slots: 9 AM, 12 PM, or 3 PM."
                    ));
        }

        // Serialize all appointment writes for this single-store calendar. The database
        // row lock closes the check-then-insert race between simultaneous customers.
        lockAppointmentBookings();
        if (appointmentRepository.existsByAppointmentDateAndAppointmentTimeAndStatusIn(
                appointment.getAppointmentDate(), appointment.getAppointmentTime(),
                List.of("PENDING", "CONFIRMED"))) {
            return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of(
                    "message", "That appointment slot was just booked. Please choose another time."
            ));
        }

        appointment.setId(null);
        appointment.setStatus("PENDING");
        appointment.setCreatedAt(null);

        Appointment saved = appointmentRepository.save(appointment);
        if (applicationEventPublisher != null) {
            applicationEventPublisher.publishEvent(new AdminNotificationEvent(
                    AdminNotificationEvent.APPOINTMENT,
                    "New appointment booked",
                    saved.getCustomerName() + " · " + saved.getAppointmentDate() + " at " + saved.getAppointmentTime(),
                    "/admin/dashboard?section=Appointments",
                    String.valueOf(saved.getId())
            ));
        }
        return ResponseEntity.status(HttpStatus.CREATED).body(AppointmentResponse.from(saved));
    }

    // Admin: View appointments in bounded, deterministic pages.
    @GetMapping
    public ResponseEntity<?> getAllAppointments(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "25") int size
    ) {
        if (page < 0 || size < 1 || size > 100) {
            return ResponseEntity.badRequest().body(Map.of(
                    "message", "Page must be non-negative and size must be between 1 and 100"
            ));
        }

        Page<AppointmentResponse> result = appointmentRepository
                .findAll(PageRequest.of(page, size, Sort.by(
                        Sort.Order.asc("appointmentDate"),
                        Sort.Order.asc("appointmentTime"),
                        Sort.Order.asc("id")
                )))
                .map(AppointmentResponse::from);
        return ResponseEntity.ok(result);
    }

    // Admin: Confirm the booking and queue its WhatsApp message without changing the visit lifecycle status.
    @PostMapping("/{id}/confirm")
    @Transactional
    public ResponseEntity<?> confirmAppointment(@PathVariable Long id) {
        lockAppointmentBookings();
        Appointment appointment = appointmentRepository.findByIdForUpdate(id).orElse(null);
        if (appointment == null) return ResponseEntity.notFound().build();
        String current = appointment.getStatus() == null ? "PENDING" : appointment.getStatus();
        if (!"PENDING".equals(current)) {
            return ResponseEntity.badRequest().body(Map.of(
                    "message", "Only pending appointments can receive a booking confirmation."
            ));
        }
        if (appointmentWhatsAppService == null) {
            return ResponseEntity.status(503).body(Map.of("message", "Appointment WhatsApp is unavailable."));
        }
        appointmentWhatsAppService.enqueueConfirmation(appointment);
        return ResponseEntity.ok(AppointmentResponse.from(appointment));
    }

    // Admin: Update appointment status
    @PutMapping("/{id}/status")
    @Transactional
    public ResponseEntity<?> updateStatus(
            @PathVariable Long id,
            @Valid @RequestBody AppointmentStatusRequest request) {

        lockAppointmentBookings();
        Appointment appointment = appointmentRepository.findByIdForUpdate(id)
                .orElse(null);

        if (appointment == null) {
            return ResponseEntity.notFound().build();
        }

        String current = appointment.getStatus() == null ? "PENDING" : appointment.getStatus();
        String status = request.status();
        boolean allowed = switch (current) {
            case "PENDING" -> Set.of("COMPLETED", "NO_SHOW", "CANCELLED").contains(status);
            case "CONFIRMED" -> Set.of("COMPLETED", "NO_SHOW", "CANCELLED").contains(status);
            default -> false;
        };
        if (current.equals(status)) {
            return ResponseEntity.ok(AppointmentResponse.from(appointment));
        }
        if (!allowed) {
            return ResponseEntity.badRequest().body(Map.of(
                    "message", "Invalid appointment transition from " + current + " to " + status + "."
            ));
        }
        appointment.setStatus(status);
        Appointment saved = appointmentRepository.save(appointment);
        return ResponseEntity.ok(AppointmentResponse.from(saved));
    }
    @GetMapping("/{id}/whatsapp")
    public ResponseEntity<?> getWhatsAppStatus(@PathVariable Long id) {
        if (!appointmentRepository.existsById(id)) return ResponseEntity.notFound().build();
        if (appointmentWhatsAppService == null) return ResponseEntity.status(503).body(Map.of("message", "Appointment WhatsApp status is unavailable."));
        return ResponseEntity.ok(appointmentWhatsAppService.status(id));
    }

    private void lockAppointmentBookings() {
        // The mutex row is infrastructure, not disposable business data. Recreate it
        // idempotently so manual test-data truncation cannot permanently disable bookings.
        // INSERT IGNORE is safe when concurrent requests both discover a missing row.
        jdbcTemplate.update(
                "INSERT IGNORE INTO appointment_booking_lock (id) VALUES (1)"
        );

        jdbcTemplate.queryForObject(
                "SELECT id FROM appointment_booking_lock WHERE id = 1 FOR UPDATE",
                Long.class
        );
    }
}
