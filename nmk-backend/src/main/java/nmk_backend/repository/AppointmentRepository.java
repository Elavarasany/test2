package nmk_backend.repository;

import nmk_backend.entity.Appointment;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

@Repository
public interface AppointmentRepository extends JpaRepository<Appointment, Long> {

    boolean existsByAppointmentDateAndAppointmentTimeAndStatusIn(
            java.time.LocalDate date,
            java.time.LocalTime time,
            List<String> statuses
    );

    // Use a native lock query for TiDB compatibility. Hibernate's generated
    // "FOR UPDATE OF alias" syntax is rejected by TiDB Serverless.
    @Query(value = """
            SELECT *
            FROM appointments
            WHERE id = :id
            FOR UPDATE
            """, nativeQuery = true)
    Optional<Appointment> findByIdForUpdate(@Param("id") Long id);
}
