package nmk_backend.repository;

import nmk_backend.entity.Customer;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.Optional;

public interface CustomerRepository extends JpaRepository<Customer, Long> {
    Optional<Customer> findByMobileNormalized(String mobileNormalized);
    Page<Customer> findAllByNameContainingIgnoreCaseOrMobileNumberContainingIgnoreCaseOrEmailContainingIgnoreCase(
            String name, String mobileNumber, String email, Pageable pageable);
}