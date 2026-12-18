package nmk_backend.repository;

import nmk_backend.entity.RazorpaySettlementEntry;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import java.util.Optional;

public interface RazorpaySettlementEntryRepository extends JpaRepository<RazorpaySettlementEntry, Long> {
    @Query(value = """
            SELECT *
            FROM razorpay_settlement_entries
            WHERE settlement_id = :settlementId
              AND provider_entity_id = :entityId
              AND entry_type = :entryType
            FOR UPDATE
            """, nativeQuery = true)
    Optional<RazorpaySettlementEntry> findBySettlementAndProviderEntityForUpdate(
            @Param("settlementId") Long settlementId,
            @Param("entityId") String providerEntityId,
            @Param("entryType") String entryType);

    @Query("SELECT entry FROM RazorpaySettlementEntry entry WHERE entry.settlement.id = :settlementId ORDER BY entry.providerCreatedAt DESC, entry.id DESC")
    Page<RazorpaySettlementEntry> findBySettlementId(
            @Param("settlementId") Long settlementId, Pageable pageable);

    @EntityGraph(attributePaths = "settlement")
    Page<RazorpaySettlementEntry> findByMatchStatusIn(
            java.util.Collection<String> matchStatuses, Pageable pageable);
}
