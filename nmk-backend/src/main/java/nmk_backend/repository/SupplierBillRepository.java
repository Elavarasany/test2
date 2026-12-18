package nmk_backend.repository;

import nmk_backend.entity.SupplierBill;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;

public interface SupplierBillRepository extends JpaRepository<SupplierBill, Long> {
    Optional<SupplierBill> findByIdempotencyKey(String idempotencyKey);
    boolean existsBySupplierIdAndInvoiceNumberIgnoreCase(Long supplierId, String invoiceNumber);

    @EntityGraph(attributePaths = {"supplier", "purchaseOrder", "purchaseOrder.supplier"})
    Page<SupplierBill> findBySupplierIdOrderByInvoiceDateDescCreatedAtDesc(Long supplierId, Pageable pageable);

    @EntityGraph(attributePaths = {"supplier", "purchaseOrder", "purchaseOrder.supplier"})
    Page<SupplierBill> findAllByOrderByInvoiceDateDescCreatedAtDesc(Pageable pageable);

    // TiDB-compatible row lock; avoid Hibernate's alias-qualified FOR UPDATE.
    @Query(value = """
            SELECT *
            FROM supplier_bills
            WHERE id = :id
            FOR UPDATE
            """, nativeQuery = true)
    Optional<SupplierBill> findByIdForUpdate(@Param("id") Long id);
}
