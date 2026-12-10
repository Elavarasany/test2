package nmk_backend.entity;

import jakarta.persistence.*;
import java.time.LocalDateTime;

@Entity
@Table(name = "online_order_whatsapp_outbox",
        uniqueConstraints = @UniqueConstraint(name = "uk_online_order_whatsapp_event", columnNames = "event_key"),
        indexes = @Index(name = "idx_online_order_whatsapp_due", columnList = "status,next_attempt_at,id"))
public class OnlineOrderWhatsAppOutbox {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "order_id", nullable = false)
    private Long orderId;

    @Column(name = "event_type", nullable = false, length = 30)
    private String eventType;

    @Column(name = "event_key", nullable = false, length = 100)
    private String eventKey;

    @Column(name = "recipient_phone", nullable = false, length = 20)
    private String recipientPhone;

    @Column(name = "template_name", nullable = false, length = 100)
    private String templateName;

    @Column(name = "template_language", nullable = false, length = 20)
    private String templateLanguage = "en";

    @Column(name = "parameter_1", nullable = false, length = 255)
    private String parameter1;

    @Column(name = "parameter_2", length = 2048)
    private String parameter2;

    @Column(name = "parameter_3", length = 100)
    private String parameter3;

    @Column(nullable = false, length = 20)
    private String status = "PENDING";

    @Column(nullable = false)
    private int attempts;

    @Column(name = "next_attempt_at", nullable = false)
    private LocalDateTime nextAttemptAt;

    @Column(name = "provider_message_id", length = 100)
    private String providerMessageId;

    @Column(name = "last_error", length = 1000)
    private String lastError;

    @Column(name = "sent_at")
    private LocalDateTime sentAt;

    @Column(name = "delivered_at")
    private LocalDateTime deliveredAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;

    @PrePersist
    void prePersist() {
        LocalDateTime now = LocalDateTime.now();
        if (nextAttemptAt == null) nextAttemptAt = now;
        if (createdAt == null) createdAt = now;
        if (updatedAt == null) updatedAt = now;
        if (status == null) status = "PENDING";
        if (templateLanguage == null) templateLanguage = "en";
    }

    @PreUpdate
    void preUpdate() {
        updatedAt = LocalDateTime.now();
    }
}
