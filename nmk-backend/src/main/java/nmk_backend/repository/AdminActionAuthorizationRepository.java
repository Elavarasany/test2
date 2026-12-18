
package nmk_backend.repository;

import nmk_backend.entity.AdminActionAuthorization;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;

public interface AdminActionAuthorizationRepository
        extends JpaRepository<AdminActionAuthorization, Long> {

    @Query(value = """
            SELECT *
            FROM admin_action_authorizations
            WHERE token_hash = :tokenHash
            FOR UPDATE
            """, nativeQuery = true)
    Optional<AdminActionAuthorization> findByTokenHashForUpdate(
            @Param("tokenHash") String tokenHash
    );
}
