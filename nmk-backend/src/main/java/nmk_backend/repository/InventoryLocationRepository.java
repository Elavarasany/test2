package nmk_backend.repository;

import nmk_backend.entity.InventoryLocation;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.repository.query.Param;
import org.springframework.data.jpa.repository.Query;

import java.util.List;
import java.util.Optional;

public interface InventoryLocationRepository
        extends JpaRepository<InventoryLocation, Long> {

    Optional<InventoryLocation> findByCode(String code);

    List<InventoryLocation> findByActiveTrue();

    boolean existsByCode(String code);

    /*
     * Use native FOR UPDATE so TiDB receives an unqualified locking clause.
     * Hibernate's PESSIMISTIC_WRITE rendering adds "OF <alias>", which TiDB
     * Serverless misinterprets during privilege checks.
     */
    @Query(value = """
            SELECT *
            FROM inventory_locations
            WHERE id = :id
            FOR UPDATE
            """, nativeQuery = true)
    Optional<InventoryLocation> findByIdForUpdate(@Param("id") Long id);
}
