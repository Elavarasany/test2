package nmk_backend.repository;

import nmk_backend.entity.PosSale;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface PosSaleRepository extends JpaRepository<PosSale, Long> {

    Optional<PosSale> findByIdempotencyKey(String idempotencyKey);

    long countByCustomer_Id(Long customerId);

    List<PosSale> findByCustomer_IdOrderByCreatedAtDesc(Long customerId);



    // Native locking queries avoid TiDB-incompatible FOR UPDATE OF alias SQL.
    @Query(value = """
            SELECT *
            FROM pos_sales
            WHERE idempotency_key = :idempotencyKey
            FOR UPDATE
            """, nativeQuery = true)
    Optional<PosSale> findByIdempotencyKeyForUpdate(@Param("idempotencyKey") String idempotencyKey);

    boolean existsByIdempotencyKey(String idempotencyKey);
    Optional<PosSale> findByInvoiceNumber(String invoiceNumber);

    @Query(value = """
            SELECT *
            FROM pos_sales
            WHERE id = :saleId
            FOR UPDATE
            """, nativeQuery = true)
    Optional<PosSale> findByIdForUpdate(@Param("saleId") Long saleId);

    List<PosSale> findAllByOrderByCreatedAtDesc();
    List<PosSale> findByLocationIdOrderByCreatedAtDesc(Long locationId);
    List<PosSale> findByCashierUsernameOrderByCreatedAtDesc(String cashierUsername);
    Page<PosSale> findByLocationId(Long locationId, Pageable pageable);

    @Query("""
        SELECT s FROM PosSale s
        WHERE s.locationId = :locationId
          AND (:from IS NULL OR s.createdAt >= :from)
          AND (:to IS NULL OR s.createdAt < :to)
        """)
    Page<PosSale> findByLocationIdAndCreatedAtRange(@Param("locationId") Long locationId,
            @Param("from") java.time.LocalDateTime from, @Param("to") java.time.LocalDateTime to, Pageable pageable);

    @Query("""
        SELECT s FROM PosSale s
        WHERE s.locationId IN :locationIds
          AND (:from IS NULL OR s.createdAt >= :from)
          AND (:to IS NULL OR s.createdAt < :to)
        """)
    Page<PosSale> findByLocationIdInAndCreatedAtRange(@Param("locationIds") java.util.Collection<Long> locationIds,
            @Param("from") java.time.LocalDateTime from, @Param("to") java.time.LocalDateTime to, Pageable pageable);

    @Query("""
        SELECT s FROM PosSale s
        WHERE (:from IS NULL OR s.createdAt >= :from)
          AND (:to IS NULL OR s.createdAt < :to)
        """)
    Page<PosSale> findAllByCreatedAtRange(@Param("from") java.time.LocalDateTime from,
            @Param("to") java.time.LocalDateTime to, Pageable pageable);

    Page<PosSale> findByLocationIdIn(java.util.Collection<Long> locationIds, Pageable pageable);

    @Query(value = """
        SELECT s.* FROM pos_sales s
        WHERE s.status = 'COMPLETED'
          AND RIGHT(REGEXP_REPLACE(COALESCE(s.customer_phone, ''), '[^0-9]', ''), 10) = :lastTen
        ORDER BY s.created_at DESC, s.id DESC
        """,
        countQuery = """
        SELECT COUNT(*) FROM pos_sales s
        WHERE s.status = 'COMPLETED'
          AND RIGHT(REGEXP_REPLACE(COALESCE(s.customer_phone, ''), '[^0-9]', ''), 10) = :lastTen
        """,
        nativeQuery = true)
    Page<PosSale> findCustomerHistoryByPhone(
            @Param("lastTen") String lastTen,
            Pageable pageable
    );

    @Query(value = """
        SELECT s.* FROM pos_sales s
        WHERE s.status = 'COMPLETED'
          AND RIGHT(REGEXP_REPLACE(COALESCE(s.customer_phone, ''), '[^0-9]', ''), 10) = :lastTen
          AND s.location_id IN (:locationIds)
        ORDER BY s.created_at DESC, s.id DESC
        """,
        countQuery = """
        SELECT COUNT(*) FROM pos_sales s
        WHERE s.status = 'COMPLETED'
          AND RIGHT(REGEXP_REPLACE(COALESCE(s.customer_phone, ''), '[^0-9]', ''), 10) = :lastTen
          AND s.location_id IN (:locationIds)
        """,
        nativeQuery = true)
    Page<PosSale> findCustomerHistoryByPhoneAndLocationIdIn(
            @Param("lastTen") String lastTen,
            @Param("locationIds") java.util.Collection<Long> locationIds,
            Pageable pageable
    );

    @Query("""
        SELECT s FROM PosSale s
        WHERE s.locationId = :locationId
          AND s.status = 'COMPLETED'
          AND s.createdAt >= :from
          AND s.createdAt < :to
        ORDER BY s.createdAt ASC, s.id ASC
    """)
    Page<PosSale> findCompletedSalesForReport(
            @Param("locationId") Long locationId,
            @Param("from") java.time.LocalDateTime from,
            @Param("to") java.time.LocalDateTime to,
            Pageable pageable
    );
}
