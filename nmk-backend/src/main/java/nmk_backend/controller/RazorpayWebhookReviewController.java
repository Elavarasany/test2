package nmk_backend.controller;

import nmk_backend.service.RazorpayWebhookReviewService;
import org.springframework.data.domain.Page;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.security.core.Authentication;

import java.util.Map;

@RestController
@RequestMapping("/api/admin/pos/payments/webhook-review")
public class RazorpayWebhookReviewController {

    private final RazorpayWebhookReviewService reviewService;

    public RazorpayWebhookReviewController(RazorpayWebhookReviewService reviewService) {
        this.reviewService = reviewService;
    }

    @PostMapping("/{eventId}/retry")
    public ResponseEntity<?> retry(
            @PathVariable Long eventId,
            @RequestBody(required = false) RetryRequest request,
            Authentication authentication
    ) {
        try {
            String actor = authentication == null ? null : authentication.getName();
            return ResponseEntity.ok(reviewService.retry(eventId, actor,
                    request == null ? null : request.reason()));
        } catch (IllegalArgumentException exception) {
            return ResponseEntity.badRequest().body(Map.of("message", exception.getMessage()));
        } catch (IllegalStateException exception) {
            return ResponseEntity.status(409).body(Map.of("message", exception.getMessage()));
        }
    }

    @GetMapping("/{eventId}/history")
    public ResponseEntity<?> history(@PathVariable Long eventId) {
        try {
            return ResponseEntity.ok(reviewService.getReviewHistory(eventId));
        } catch (IllegalArgumentException exception) {
            return ResponseEntity.badRequest().body(Map.of("message", exception.getMessage()));
        }
    }

    public record RetryRequest(String reason) {}

    @GetMapping
    public ResponseEntity<?> getManualReviewQueue(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "25") int size
    ) {
        try {
            Page<?> result = reviewService.getManualReviewQueue(page, size);
            return ResponseEntity.ok(result);
        } catch (IllegalArgumentException exception) {
            return ResponseEntity.badRequest().body(Map.of("message", exception.getMessage()));
        }
    }
}
