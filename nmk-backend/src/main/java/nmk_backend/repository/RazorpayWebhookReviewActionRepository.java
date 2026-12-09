package nmk_backend.repository;

import nmk_backend.entity.RazorpayWebhookReviewAction;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;

public interface RazorpayWebhookReviewActionRepository
        extends JpaRepository<RazorpayWebhookReviewAction, Long> {
    List<RazorpayWebhookReviewAction> findByWebhookEventIdOrderByCreatedAtDesc(Long webhookEventId);
}
