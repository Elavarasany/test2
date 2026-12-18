package nmk_backend.repository;

import nmk_backend.entity.StockCountLine;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface StockCountLineRepository extends JpaRepository<StockCountLine, Long> {
    List<StockCountLine> findBySessionIdOrderByIdAsc(Long sessionId);

    @Query(value = """
            SELECT *
            FROM stock_count_lines
            WHERE id = :lineId
              AND session_id = :sessionId
            FOR UPDATE
            """, nativeQuery = true)
    Optional<StockCountLine> findBySessionAndIdForUpdate(
            @Param("sessionId") Long sessionId,
            @Param("lineId") Long lineId
    );
}