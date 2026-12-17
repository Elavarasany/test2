package nmk_backend.repository;

import nmk_backend.entity.Customer;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import java.util.Optional;

public interface CustomerRepository extends JpaRepository<Customer, Long> {
    Optional<Customer> findByMobileNormalized(String mobileNormalized);
    Page<Customer> findAllByNameContainingIgnoreCaseOrMobileNumberContainingIgnoreCaseOrEmailContainingIgnoreCase(
            String name, String mobileNumber, String email, Pageable pageable);

    @Query("""
        SELECT c
        FROM Customer c
        WHERE EXISTS (SELECT o.id FROM Order o WHERE o.customer = c)
        ORDER BY c.updatedAt DESC
    """)
    Page<Customer> findCustomersWithOnlineOrders(Pageable pageable);

    @Query("""
        SELECT c
        FROM Customer c
        WHERE EXISTS (SELECT o.id FROM Order o WHERE o.customer = c)
          AND (
              LOWER(COALESCE(c.name, '')) LIKE LOWER(CONCAT('%', :term, '%'))
              OR LOWER(COALESCE(c.mobileNumber, '')) LIKE LOWER(CONCAT('%', :term, '%'))
              OR LOWER(COALESCE(c.email, '')) LIKE LOWER(CONCAT('%', :term, '%'))
          )
        ORDER BY c.updatedAt DESC
    """)
    Page<Customer> searchCustomersWithOnlineOrders(
            @org.springframework.data.repository.query.Param("term") String term,
            Pageable pageable);
}