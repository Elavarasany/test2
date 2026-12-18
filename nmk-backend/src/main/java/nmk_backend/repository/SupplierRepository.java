package nmk_backend.repository;

import nmk_backend.entity.Supplier;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

import java.util.List;
import java.util.Optional;

public interface SupplierRepository extends JpaRepository<Supplier, Long> {
    @Query(value = "SELECT * FROM suppliers WHERE id = :id FOR UPDATE", nativeQuery = true)
    Optional<Supplier> findByIdForUpdate(@Param("id") Long id);

    boolean existsByNameIgnoreCase(String name);
    Page<Supplier> findAllByOrderByNameAsc(Pageable pageable);
    Optional<Supplier> findByNameIgnoreCase(String name);
}