package nmk_backend.repository;

import nmk_backend.entity.AdminAuditChainState;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;

public interface AdminAuditChainStateRepository extends JpaRepository<AdminAuditChainState, Integer> {

    /*
     * Keep the row lock, but issue the MySQL-compatible locking clause directly.
     * Hibernate's PESSIMISTIC_WRITE lock rendering adds "OF <alias>", which TiDB
     * interprets incorrectly for this query and rejects as a table privilege error.
     */
    @Query(value = """
            SELECT *
            FROM admin_audit_chain_state
            WHERE id = :id
            FOR UPDATE
            """, nativeQuery = true)
    Optional<AdminAuditChainState> findByIdForUpdate(@Param("id") Integer id);
}
