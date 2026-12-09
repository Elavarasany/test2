package nmk_backend.repository;

import nmk_backend.entity.StockMovement;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface StockMovementRepository
        extends JpaRepository<StockMovement, Long> {

    Optional<StockMovement> findByIdempotencyKey(String idempotencyKey);

    boolean existsByIdempotencyKey(String idempotencyKey);

    List<StockMovement> findByLocationIdAndVariantIdOrderByCreatedAtDesc(
            Long locationId,
            Long variantId
    );

    @Query(
            value = """
                    select movement
                    from StockMovement movement
                    join fetch movement.location
                    join fetch movement.variant variant
                    join fetch variant.product
                    where movement.location.id = :locationId
                      and (:variantId is null or movement.variant.id = :variantId)
                      and (:search is null or
                           lower(coalesce(variant.product.name, '')) like concat('%', :search, '%') or
                           lower(coalesce(variant.variantName, '')) like concat('%', :search, '%') or
                           lower(coalesce(variant.sku, '')) like concat('%', :search, '%') or
                           lower(coalesce(movement.movementType, '')) like concat('%', :search, '%') or
                           lower(coalesce(movement.referenceType, '')) like concat('%', :search, '%') or
                           lower(coalesce(movement.reason, '')) like concat('%', :search, '%'))
                    order by movement.createdAt desc, movement.id desc
                    """,
            countQuery = """
                    select count(movement)
                    from StockMovement movement
                    join movement.variant variant
                    join variant.product product
                    where movement.location.id = :locationId
                      and (:variantId is null or movement.variant.id = :variantId)
                      and (:search is null or
                           lower(coalesce(variant.product.name, '')) like concat('%', :search, '%') or
                           lower(coalesce(variant.variantName, '')) like concat('%', :search, '%') or
                           lower(coalesce(variant.sku, '')) like concat('%', :search, '%') or
                           lower(coalesce(movement.movementType, '')) like concat('%', :search, '%') or
                           lower(coalesce(movement.referenceType, '')) like concat('%', :search, '%') or
                           lower(coalesce(movement.reason, '')) like concat('%', :search, '%'))
                    """
    )
    Page<StockMovement> findHistory(
            @Param("locationId") Long locationId,
            @Param("variantId") Long variantId,
            @Param("search") String search,
            Pageable pageable
    );

    @Query(value = """
            SELECT COUNT(*) FROM stock_movements
            WHERE location_id = :locationId AND variant_id = :variantId
              AND created_at >= :receiptCreatedAt
              AND movement_type NOT IN ('RESERVATION','RELEASE')
              AND NOT ((reference_type = :receiptReferenceType AND reference_id = :receiptReferenceId)
                       OR (reference_type = 'LANDED_COST_ALLOCATION' AND reference_id = :receiptReferenceId))
            """, nativeQuery = true)
    long countStockChangingMovementsAfterReceipt(
            @Param("locationId") Long locationId,
            @Param("variantId") Long variantId,
            @Param("receiptCreatedAt") java.time.LocalDateTime receiptCreatedAt,
            @Param("receiptReferenceType") String receiptReferenceType,
            @Param("receiptReferenceId") Long receiptReferenceId
    );

    List<StockMovement> findByReferenceTypeAndReferenceId(
            String referenceType,
            Long referenceId
    );

    List<StockMovement> findByReferenceTypeAndReferenceIdAndLocationIdAndVariantIdOrderByIdAsc(
            String referenceType,
            Long referenceId,
            Long locationId,
            Long variantId
    );
}
