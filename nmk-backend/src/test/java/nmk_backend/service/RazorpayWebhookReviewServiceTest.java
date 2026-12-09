package nmk_backend.service;

import nmk_backend.entity.RazorpayWebhookEvent;
import nmk_backend.entity.RazorpayWebhookReviewAction;
import nmk_backend.repository.RazorpayWebhookEventRepository;
import nmk_backend.repository.RazorpayWebhookReviewActionRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import tools.jackson.databind.ObjectMapper;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class RazorpayWebhookReviewServiceTest {

    @Mock
    private RazorpayWebhookEventRepository repository;

    @Mock
    private RazorpayWebhookReviewActionRepository actionRepository;

    @Test
    void reviewQueueExposesRefundIdentifiersButNotRawPayload() {
        RazorpayWebhookEvent event = new RazorpayWebhookEvent();
        event.setEventId("evt_123");
        event.setEventType("refund.processed");
        event.setStatus("MANUAL_REVIEW");
        event.setAttemptCount(1);
        event.setProcessingError("Requires provider reconciliation");
        event.setRawPayload("""
                {
                  "event":"refund.processed",
                  "payload":{"refund":{"entity":{
                    "id":"rfnd_123",
                    "payment_id":"pay_123",
                    "amount":5000,
                    "currency":"INR",
                    "status":"processed"
                  }}}
                }
                """);

        when(repository.findByStatusOrderByReceivedAtAsc(
                eq("MANUAL_REVIEW"), any(PageRequest.class)
        )).thenReturn(new PageImpl<>(List.of(event)));

        var result = new RazorpayWebhookReviewService(
                repository, new ObjectMapper(), actionRepository
        ).getManualReviewQueue(0, 25);

        assertEquals(1, result.getTotalElements());
        var item = result.getContent().get(0);
        assertEquals("evt_123", item.eventId());
        assertEquals("refund.processed", item.eventType());
        assertEquals("rfnd_123", item.resourceId());
        assertEquals("pay_123", item.paymentId());
        assertEquals(5000L, item.amountPaise());
        assertEquals("INR", item.currency());
        assertEquals("processed", item.providerStatus());
        assertFalse(item.toString().contains("rawPayload"));
        verify(repository).findByStatusOrderByReceivedAtAsc(
                eq("MANUAL_REVIEW"), any(PageRequest.class)
        );
    }

    @Test
    void malformedPayloadRemainsVisibleWithoutRawJson() {
        RazorpayWebhookEvent event = new RazorpayWebhookEvent();
        event.setEventId("evt_bad");
        event.setEventType("refund.processed");
        event.setStatus("MANUAL_REVIEW");
        event.setRawPayload("not-json");

        when(repository.findByStatusOrderByReceivedAtAsc(
                eq("MANUAL_REVIEW"), any(PageRequest.class)
        )).thenReturn(new PageImpl<>(List.of(event)));

        var item = new RazorpayWebhookReviewService(
                repository, new ObjectMapper(), actionRepository
        ).getManualReviewQueue(0, 25).getContent().get(0);

        assertEquals("evt_bad", item.eventId());
        assertNull(item.resourceId());
        assertNull(item.paymentId());
        assertNull(item.amountPaise());
    }

    @Test
    void invalidPaginationIsRejected() {
        var service = new RazorpayWebhookReviewService(
                repository, new ObjectMapper(), actionRepository
        );

        assertThrows(IllegalArgumentException.class,
                () -> service.getManualReviewQueue(-1, 25));
        assertThrows(IllegalArgumentException.class,
                () -> service.getManualReviewQueue(0, 101));
        verifyNoInteractions(repository);
    }
    @Test
    void managerRetrySchedulesOnlyManualReviewEventAndPersistsReason() {
        RazorpayWebhookEvent event = new RazorpayWebhookEvent();
        event.setEventId("evt_manual");
        event.setStatus("MANUAL_REVIEW");
        event.setAttemptCount(8);
        event.setProcessingError("Provider amount mismatch");
        event.setClaimToken(null);

        when(repository.findByIdForUpdate(42L)).thenReturn(java.util.Optional.of(event));
        when(actionRepository.saveAndFlush(any(RazorpayWebhookReviewAction.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        var result = new RazorpayWebhookReviewService(
                repository, new ObjectMapper(), actionRepository
        ).retry(42L, "manager.one", "Verified provider status and corrected mapping");

        assertEquals(42L, result.webhookEventId());
        assertEquals("RETRY", result.status());
        assertEquals("manager.one", result.reviewedBy());
        assertEquals(0, event.getAttemptCount());
        assertNotNull(event.getNextAttemptAt());
        assertNull(event.getClaimToken());
        assertNull(event.getProcessingStartedAt());

        var actionCaptor = org.mockito.ArgumentCaptor.forClass(RazorpayWebhookReviewAction.class);
        verify(actionRepository).saveAndFlush(actionCaptor.capture());
        assertEquals(42L, actionCaptor.getValue().getWebhookEventId());
        assertEquals("manager.one", actionCaptor.getValue().getActorUsername());
        assertEquals("RETRY_REQUESTED", actionCaptor.getValue().getAction());
        assertEquals("Verified provider status and corrected mapping", actionCaptor.getValue().getReason());
        verify(repository).saveAndFlush(event);
    }

    @Test
    void retryCannotBeUsedToResolveAnEventOutsideManualReview() {
        RazorpayWebhookEvent event = new RazorpayWebhookEvent();
        event.setStatus("PROCESSED");
        when(repository.findByIdForUpdate(9L)).thenReturn(java.util.Optional.of(event));

        var service = new RazorpayWebhookReviewService(
                repository, new ObjectMapper(), actionRepository
        );
        assertThrows(IllegalStateException.class,
                () -> service.retry(9L, "admin.one", "Investigated provider status"));
        verifyNoInteractions(actionRepository);
        verify(repository, never()).saveAndFlush(any());
    }

    @Test
    void retryRequiresReviewerAndMeaningfulReason() {
        var service = new RazorpayWebhookReviewService(
                repository, new ObjectMapper(), actionRepository
        );
        assertThrows(IllegalArgumentException.class,
                () -> service.retry(1L, " ", "Reason long enough"));
        assertThrows(IllegalArgumentException.class,
                () -> service.retry(1L, "admin.one", "short"));
        verifyNoInteractions(repository, actionRepository);
    }


}
