package nmk_backend.repository;

import nmk_backend.entity.PosRegister;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface PosRegisterRepository extends JpaRepository<PosRegister, Long> {
    List<PosRegister> findByLocationIdAndActiveTrueOrderByRegisterCode(Long locationId);
    boolean existsByLocationIdAndRegisterCodeIgnoreCase(Long locationId, String registerCode);
    Optional<PosRegister> findByLocationIdAndRegisterCodeIgnoreCase(Long locationId, String registerCode);

    /*
     * Keep pessimistic row locking while avoiding Hibernate's alias-qualified
     * "FOR UPDATE OF" clause, which TiDB Serverless rejects.
     */
    @Query(value = """
            SELECT *
            FROM pos_registers
            WHERE id = :id
            FOR UPDATE
            """, nativeQuery = true)
    Optional<PosRegister> findByIdForUpdate(@Param("id") Long id);
}
