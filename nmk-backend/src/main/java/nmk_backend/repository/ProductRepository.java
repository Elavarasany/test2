
package nmk_backend.repository;

import nmk_backend.entity.Product;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public interface ProductRepository extends JpaRepository<Product, Long> {

    Page<Product> findByActiveTrueAndArchivedAtIsNull(Pageable pageable);

    Page<Product> findByArchivedAtIsNotNull(Pageable pageable);

    @Query("""
        SELECT p
        FROM Product p
        WHERE p.active = true
          AND p.websiteVisible = true
          AND p.archivedAt IS NULL
          AND EXISTS (
              SELECT v.id FROM ProductVariant v
              WHERE v.product = p AND v.active = true
          )
    """)
    Page<Product> findActiveProductsWithActiveVariants(Pageable pageable);


    // Native row lock avoids Hibernate's "FOR UPDATE OF alias" SQL,
    // which TiDB Serverless does not handle consistently.
    @Query(value = """
            SELECT *
            FROM products
            WHERE id = :id
            FOR UPDATE
            """, nativeQuery = true)
    Optional<Product> findByIdForUpdate(@Param("id") Long id);

    @Modifying(flushAutomatically = true)
    @Query("""
        UPDATE Product p
        SET p.stockQuantity = p.stockQuantity - :quantity,
            p.version = p.version + 1
        WHERE p.id = :productId
          AND p.active = true
          AND p.archivedAt IS NULL
          AND p.stockQuantity >= :quantity
    """)
    int reserveStock(
            @Param("productId") Long productId,
            @Param("quantity") Integer quantity
    );

    @Modifying(flushAutomatically = true)
    @Query("""
        UPDATE Product p
        SET p.stockQuantity = p.stockQuantity + :quantity,
            p.version = p.version + 1
        WHERE p.id = :productId
    """)
    int releaseStock(
            @Param("productId") Long productId,
            @Param("quantity") Integer quantity
    );
}
