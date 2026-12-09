package nmk_backend.service;

import nmk_backend.dto.RazorpayWebhookReviewItem;
import nmk_backend.entity.RazorpayWebhookEvent;
import nmk_backend.entity.RazorpayWebhookReviewAction;
import nmk_backend.repository.RazorpayWebhookEventRepository;
import nmk_backend.repository.RazorpayWebhookReviewActionRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import java.time.LocalDateTime;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Service
public class RazorpayWebhookReviewService {

    private final RazorpayWebhookEventRepository repository;
    private final ObjectMapper objectMapper;
    private final RazorpayWebhookReviewActionRepository actionRepository;

    public RazorpayWebhookReviewService(
            RazorpayWebhookEventRepository repository,
            ObjectMapper objectMapper,
            RazorpayWebhookReviewActionRepository actionRepository
    ) {
        this.repository = repository;
        this.objectMapper = objectMapper;
        this.actionRepository = actionRepository;
    }

    @Transactional(readOnly = true)
    public Page<RazorpayWebhookReviewItem> getManualReviewQueue(int page, int size) {
        if (page < 0) {
            throw new IllegalArgumentException("Page index cannot be negative");
        }
        if (size < 1 || size > 100) {
            throw new IllegalArgumentException("Page size must be between 1 and 100");
        }

        return repository.findByStatusOrderByReceivedAtAsc(
                "MANUAL_REVIEW",
                PageRequest.of(page, size, Sort.by(Sort.Direction.ASC, "receivedAt"))
        ).map(this::toReviewItem);
    }

    /**
     * Schedules one explicit retry after an administrator/manager has investigated
     * the provider-side exception. This never marks an order paid or creates a refund.
     */
    @Transactional
    public RetryResult retry(Long eventId, String actorUsername, String reason) {
        if (eventId == null || eventId <= 0) {
            throw new IllegalArgumentException("Webhook event ID is invalid");
        }
        if (actorUsername == null || actorUsername.isBlank() || actorUsername.length() > 100) {
            throw new IllegalArgumentException("A valid reviewer identity is required");
        }
        String normalizedReason = reason == null ? "" : reason.trim();
        if (normalizedReason.length() < 10 || normalizedReason.length() > 500) {
            throw new IllegalArgumentException("Review reason must contain 10 to 500 characters");
        }

        RazorpayWebhookEvent event = repository.findByIdForUpdate(eventId)
                .orElseThrow(() -> new IllegalArgumentException("Webhook event was not found"));
        if (!"MANUAL_REVIEW".equals(event.getStatus())) {
            throw new IllegalStateException("Only events in MANUAL_REVIEW can be retried");
        }

        RazorpayWebhookReviewAction action = new RazorpayWebhookReviewAction();
        action.setWebhookEventId(eventId);
        action.setActorUsername(actorUsername);
        action.setAction("RETRY_REQUESTED");
        action.setReason(normalizedReason);
        RazorpayWebhookReviewAction savedAction = actionRepository.saveAndFlush(action);

        LocalDateTime scheduledAt = LocalDateTime.now();
        event.setStatus("RETRY");
        event.setAttemptCount(0);
        event.setNextAttemptAt(scheduledAt);
        event.setClaimToken(null);
        event.setProcessingStartedAt(null);
        event.setProcessedAt(null);
        repository.saveAndFlush(event);

        return new RetryResult(savedAction.getId(), eventId, event.getStatus(),
                scheduledAt, actorUsername);
    }

    @Transactional(readOnly = true)
    public List<ReviewActionItem> getReviewHistory(Long eventId) {
        if (eventId == null || eventId <= 0) {
            throw new IllegalArgumentException("Webhook event ID is invalid");
        }
        if (!repository.existsById(eventId)) {
            throw new IllegalArgumentException("Webhook event was not found");
        }
        return actionRepository.findByWebhookEventIdOrderByCreatedAtDesc(eventId).stream()
                .map(action -> new ReviewActionItem(action.getId(), action.getWebhookEventId(),
                        action.getActorUsername(), action.getAction(), action.getReason(),
                        action.getCreatedAt()))
                .toList();
    }

    public record RetryResult(Long reviewActionId, Long webhookEventId, String status,
                              LocalDateTime scheduledAt, String reviewedBy) {}

    public record ReviewActionItem(Long id, Long webhookEventId, String actorUsername,
                                   String action, String reason, LocalDateTime createdAt) {}

    private RazorpayWebhookReviewItem toReviewItem(RazorpayWebhookEvent event) {
        String resourceId = null;
        String paymentId = null;
        String orderId = null;
        Long amountPaise = null;
        String currency = null;
        String providerStatus = null;

        try {
            JsonNode root = objectMapper.readTree(event.getRawPayload());
            JsonNode payload = root.path("payload");
            JsonNode resource = payload.path("refund").path("entity");
            if (resource.isMissingNode() || resource.isNull()) {
                resource = payload.path("payment").path("entity");
            }

            resourceId = textOrNull(resource.path("id"));
            paymentId = textOrNull(resource.path("payment_id"));
            orderId = textOrNull(resource.path("order_id"));
            currency = textOrNull(resource.path("currency"));
            providerStatus = textOrNull(resource.path("status"));

            JsonNode amount = resource.path("amount");
            if (amount.canConvertToLong()) {
                amountPaise = amount.longValue();
            }
        } catch (Exception ignored) {
            // Keep malformed payloads visible by event metadata without exposing raw JSON.
        }

        return new RazorpayWebhookReviewItem(
                event.getId(),
                event.getEventId(),
                event.getEventType(),
                event.getStatus(),
                event.getReceivedAt(),
                event.getAttemptCount(),
                event.getProcessingError(),
                resourceId,
                paymentId,
                orderId,
                amountPaise,
                currency,
                providerStatus
        );
    }

    private String textOrNull(JsonNode node) {
        if (node == null || node.isMissingNode() || node.isNull()) {
            return null;
        }
        String value = node.asText("");
        return value.isBlank() ? null : value;
    }
}
