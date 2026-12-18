package nmk_backend.repository;

import nmk_backend.entity.RazorpaySettlement;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;

public interface RazorpaySettlementRepository extends JpaRepository<RazorpaySettlement, Long> {
    Optional<RazorpaySettlement> findByProviderSettlementId(String providerSettlementId);

    @Query(value = "SELECT * FROM razorpay_settlements WHERE provider_settlement_id = :providerId FOR UPDATE", nativeQuery = true)
    Optional<RazorpaySettlement> findByProviderSettlementIdForUpdate(
            @Param("providerId") String providerSettlementId);
}
