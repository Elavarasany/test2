package nmk_backend.repository;

import nmk_backend.entity.RazorpayDispute;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;

public interface RazorpayDisputeRepository extends JpaRepository<RazorpayDispute, Long> {
    Optional<RazorpayDispute> findByProviderDisputeId(String providerDisputeId);

    @Query(value = "SELECT * FROM razorpay_disputes WHERE provider_dispute_id = :providerId FOR UPDATE", nativeQuery = true)
    Optional<RazorpayDispute> findByProviderDisputeIdForUpdate(
            @Param("providerId") String providerDisputeId);

    Page<RazorpayDispute> findAllByOrderByRespondByAscProviderCreatedAtDesc(Pageable pageable);
}
