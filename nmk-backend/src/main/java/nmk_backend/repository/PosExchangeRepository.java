package nmk_backend.repository;

import nmk_backend.entity.PosExchange;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface PosExchangeRepository extends JpaRepository<PosExchange, Long> {
    Optional<PosExchange> findByIdempotencyKey(String idempotencyKey);

    java.util.List<PosExchange> findByOriginalSaleIdOrderByCreatedAtDesc(Long originalSaleId);

    @org.springframework.data.jpa.repository.Query(value = """
            SELECT *
            FROM pos_exchanges
            WHERE idempotency_key = :key
            FOR UPDATE
            """, nativeQuery = true)
    Optional<PosExchange> findByIdempotencyKeyForUpdate(
        @org.springframework.data.repository.query.Param("key") String key
    );
}
