
package nmk_backend.repository;

import nmk_backend.entity.ProductVariant;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.repository.query.Param;
import org.springframework.data.jpa.repository.Query;

import java.util.List;
import java.util.Optional;

public interface ProductVariantRepository
        extends JpaRepository<ProductVariant, Long> {

    Optional<ProductVariant> findBySku(String sku);

    Optional<ProductVariant> findByBarcode(String barcode);

    List<ProductVariant> findByProductId(Long productId);

    List<ProductVariant> findByProductIdAndActiveTrue(Long productId);

    List<ProductVariant> findByProductIdInAndActiveTrue(List<Long> productIds);

    boolean existsBySku(String sku);

    boolean existsByBarcode(String barcode);

    @Query("SELECT v.product.id FROM ProductVariant v WHERE v.id = :variantId")
    Optional<Long> findProductIdByVariantId(
            @Param("variantId") Long variantId
    );

    // TiDB-compatible row lock; avoid Hibernate's alias-qualified FOR UPDATE.
    @Query(value = """
            SELECT *
            FROM product_variants
            WHERE id = :id
            FOR UPDATE
            """, nativeQuery = true)
    Optional<ProductVariant> findByIdForUpdate(@Param("id") Long id);
}
