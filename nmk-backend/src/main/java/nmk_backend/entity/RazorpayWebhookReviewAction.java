package nmk_backend.entity;

import jakarta.persistence.*;
import java.time.LocalDateTime;

@Entity
@Table(name = "razorpay_webhook_review_actions", indexes = {
        @Index(name = "idx_webhook_review_event_created", columnList = "webhook_event_id, created_at")
})
public class RazorpayWebhookReviewAction {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "webhook_event_id", nullable = false)
    private Long webhookEventId;

    @Column(name = "actor_username", nullable = false, length = 100)
    private String actorUsername;

    @Column(nullable = false, length = 30)
    private String action;

    @Column(nullable = false, length = 500)
    private String reason;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @PrePersist
    void prePersist() {
        if (createdAt == null) createdAt = LocalDateTime.now();
    }

    public Long getId() { return id; }
    public Long getWebhookEventId() { return webhookEventId; }
    public void setWebhookEventId(Long value) { webhookEventId = value; }
    public String getActorUsername() { return actorUsername; }
    public void setActorUsername(String value) { actorUsername = value; }
    public String getAction() { return action; }
    public void setAction(String value) { action = value; }
    public String getReason() { return reason; }
    public void setReason(String value) { reason = value; }
    public LocalDateTime getCreatedAt() { return createdAt; }
}
