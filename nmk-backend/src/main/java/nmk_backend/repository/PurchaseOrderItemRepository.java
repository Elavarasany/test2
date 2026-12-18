package nmk_backend.repository;

import nmk_backend.entity.PurchaseOrderItem;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;

public interface PurchaseOrderItemRepository extends JpaRepository<PurchaseOrderItem, Long> {
    @Query(value = """
            SELECT *
            FROM purchase_order_items
            WHERE id = :itemId
              AND purchase_order_id = :orderId
            FOR UPDATE
            """, nativeQuery = true)
    Optional<PurchaseOrderItem> findByOrderAndIdForUpdate(
            @Param("orderId") Long orderId,
            @Param("itemId") Long itemId
    );
}