package nmk_backend.repository;

import nmk_backend.entity.StockCountSession;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface StockCountSessionRepository extends JpaRepository<StockCountSession, Long> {
    Optional<StockCountSession> findFirstByLocationIdAndStatusInOrderByStartedAtDesc(
            Long locationId, List<String> statuses
    );

    @Query(value = """
            SELECT *
            FROM stock_count_sessions
            WHERE id = :id
            FOR UPDATE
            """, nativeQuery = true)
    Optional<StockCountSession> findByIdForUpdate(@Param("id") Long id);
}