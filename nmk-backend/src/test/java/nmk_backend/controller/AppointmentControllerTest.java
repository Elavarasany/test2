package nmk_backend.controller;

import nmk_backend.entity.Appointment;
import nmk_backend.dto.AppointmentResponse;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import java.util.List;
import nmk_backend.repository.AppointmentRepository;
import nmk_backend.service.AdminActionAuthorizationService;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class AppointmentControllerTest {

    private final AppointmentRepository repository = mock(AppointmentRepository.class);
    private final JdbcTemplate jdbcTemplate = mock(JdbcTemplate.class);
    private final AdminActionAuthorizationService authorizationService =
            mock(AdminActionAuthorizationService.class);
    private final Clock clock = Clock.fixed(
            Instant.parse("2026-12-04T04:30:00Z"),
            ZoneId.of("Asia/Kolkata")
    );
    private final AppointmentController controller =
            new AppointmentController(repository, authorizationService, jdbcTemplate, "Asia/Kolkata", clock);

    @Test
    void rejectsAppointmentDateBeforeShopLocalToday() {
        Appointment appointment = validAppointment();
        appointment.setAppointmentDate(
                LocalDate.now(clock).minusDays(1));

        var response = controller.bookAppointment(appointment);

        assertEquals(HttpStatus.BAD_REQUEST, response.getStatusCode());
        verifyNoInteractions(repository);
    }

    @Test
    void rejectsAppointmentTimeThatHasAlreadyPassedToday() {
        Appointment appointment = validAppointment();
        appointment.setAppointmentTime(LocalTime.MIDNIGHT);

        var response = controller.bookAppointment(appointment);

        assertEquals(HttpStatus.BAD_REQUEST, response.getStatusCode());
        verifyNoInteractions(repository, jdbcTemplate);
    }

    @Test
    void acceptsAppointmentOnShopLocalToday() {
        Appointment appointment = validAppointment();
        appointment.setAppointmentDate(LocalDate.now(clock));
        when(jdbcTemplate.queryForObject(anyString(), eq(Long.class))).thenReturn(1L);
        when(repository.existsByAppointmentDateAndAppointmentTimeAndStatusIn(any(), any(), anyList())).thenReturn(false);
        when(repository.save(any(Appointment.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        var response = controller.bookAppointment(appointment);

        assertEquals(HttpStatus.CREATED, response.getStatusCode());
        assertEquals("PENDING", ((AppointmentResponse) response.getBody()).status());
        verify(repository).save(appointment);
    }

    @Test
    void rejectsAlreadyBookedSlotWithConflict() {
        Appointment appointment = validAppointment();
        when(jdbcTemplate.queryForObject(anyString(), eq(Long.class))).thenReturn(1L);
        when(repository.existsByAppointmentDateAndAppointmentTimeAndStatusIn(
                any(), any(), anyList())).thenReturn(true);

        var response = controller.bookAppointment(appointment);

        assertEquals(HttpStatus.CONFLICT, response.getStatusCode());
        verify(repository, never()).save(any());
    }

    @Test
    void returnsAppointmentsInDeterministicPages() {
        Appointment appointment = validAppointment();
        appointment.setId(12L);
        when(repository.findAll(any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(appointment)));

        var response = controller.getAllAppointments(0, 25);

        assertEquals(HttpStatus.OK, response.getStatusCode());
        Page<?> page = (Page<?>) response.getBody();
        assertNotNull(page);
        assertEquals(1, page.getTotalElements());
        assertEquals(12L, ((AppointmentResponse) page.getContent().get(0)).id());
    }

    @Test
    void rejectsInvalidAppointmentPageBounds() {
        assertEquals(HttpStatus.BAD_REQUEST, controller.getAllAppointments(-1, 25).getStatusCode());
        assertEquals(HttpStatus.BAD_REQUEST, controller.getAllAppointments(0, 0).getStatusCode());
        assertEquals(HttpStatus.BAD_REQUEST, controller.getAllAppointments(0, 101).getStatusCode());
        verifyNoInteractions(repository);
    }


    @Test
    void allowsPendingAppointmentToBeFinalizedAfterVisit() {
        Appointment appointment = validAppointment();
        appointment.setId(7L);
        appointment.setStatus("PENDING");
        when(jdbcTemplate.queryForObject(anyString(), eq(Long.class))).thenReturn(1L);
        when(repository.findByIdForUpdate(7L)).thenReturn(java.util.Optional.of(appointment));
        when(repository.save(appointment)).thenReturn(appointment);

        var response = controller.updateStatus(7L, new nmk_backend.dto.AppointmentStatusRequest("COMPLETED"));

        assertEquals(HttpStatus.OK, response.getStatusCode());
        assertEquals("COMPLETED", ((AppointmentResponse) response.getBody()).status());
        verify(repository).save(appointment);
    }

    @Test
    void allowsConfirmedAppointmentToBeCompleted() {
        Appointment appointment = validAppointment();
        appointment.setId(8L);
        appointment.setStatus("CONFIRMED");
        when(jdbcTemplate.queryForObject(anyString(), eq(Long.class))).thenReturn(1L);
        when(repository.findByIdForUpdate(8L)).thenReturn(java.util.Optional.of(appointment));
        when(repository.save(appointment)).thenReturn(appointment);

        var response = controller.updateStatus(8L, new nmk_backend.dto.AppointmentStatusRequest("COMPLETED"));

        assertEquals(HttpStatus.OK, response.getStatusCode());
        assertEquals("COMPLETED", ((AppointmentResponse) response.getBody()).status());
    }

    private Appointment validAppointment() {
        Appointment appointment = new Appointment();
        appointment.setCustomerName("Test Customer");
        appointment.setPhone("9876543210");
        appointment.setAppointmentDate(LocalDate.now(clock));
        appointment.setAppointmentTime(LocalTime.of(12, 0));
        return appointment;
    }
}
