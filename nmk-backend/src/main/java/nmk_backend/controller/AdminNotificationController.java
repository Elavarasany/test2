package nmk_backend.controller;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import nmk_backend.service.AdminNotificationService;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/admin/notifications")
public class AdminNotificationController {
    private final JdbcTemplate jdbcTemplate;
    private final AdminNotificationService notificationService;

    public AdminNotificationController(
            JdbcTemplate jdbcTemplate,
            AdminNotificationService notificationService
    ) {
        this.jdbcTemplate = jdbcTemplate;
        this.notificationService = notificationService;
    }

    @GetMapping
    public ResponseEntity<?> getNotifications(Authentication authentication) {
        String username = authentication.getName();
        List<Map<String, Object>> notifications = jdbcTemplate.queryForList("""
                SELECT id, notification_type AS type, title, body, target_path AS targetPath,
                       entity_id AS entityId, created_at AS createdAt, read_at AS readAt
                FROM admin_notifications
                WHERE admin_username = ?
                ORDER BY created_at DESC, id DESC
                LIMIT 50
                """, username);
        Map<String, Integer> counts = new HashMap<>();
        jdbcTemplate.queryForList("""
                SELECT notification_type AS type, COUNT(*) AS total
                FROM admin_notifications
                WHERE admin_username = ? AND read_at IS NULL
                GROUP BY notification_type
                """, username).forEach(row ->
                counts.put(String.valueOf(row.get("type")), ((Number) row.get("total")).intValue())
        );
        return ResponseEntity.ok(Map.of(
                "notifications", notifications,
                "unread", Map.of(
                        "orders", counts.getOrDefault("ORDER", 0),
                        "appointments", counts.getOrDefault("APPOINTMENT", 0),
                        "total", counts.values().stream().mapToInt(Integer::intValue).sum()
                ),
                "pushEnabled", !notificationService.publicKey().isBlank()
        ));
    }

    @GetMapping("/public-key")
    public ResponseEntity<?> getPublicKey() {
        String key = notificationService.publicKey();
        return ResponseEntity.ok(Map.of("enabled", !key.isBlank(), "publicKey", key));
    }

    @PostMapping("/read-category/{type}")
    public ResponseEntity<?> markCategoryRead(
            @PathVariable String type,
            Authentication authentication
    ) {
        String normalized = type == null ? "" : type.trim().toUpperCase();
        if (!List.of("ORDER", "APPOINTMENT").contains(normalized)) {
            return ResponseEntity.badRequest().body(Map.of("message", "Unknown notification category."));
        }
        jdbcTemplate.update("""
                UPDATE admin_notifications
                SET read_at = CURRENT_TIMESTAMP
                WHERE admin_username = ? AND notification_type = ? AND read_at IS NULL
                """, authentication.getName(), normalized);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/{id}/read")
    public ResponseEntity<?> markRead(@PathVariable long id, Authentication authentication) {
        jdbcTemplate.update("""
                UPDATE admin_notifications
                SET read_at = CURRENT_TIMESTAMP
                WHERE id = ? AND admin_username = ? AND read_at IS NULL
                """, id, authentication.getName());
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/read-all")
    public ResponseEntity<?> markAllRead(Authentication authentication) {
        jdbcTemplate.update("""
                UPDATE admin_notifications SET read_at = CURRENT_TIMESTAMP
                WHERE admin_username = ? AND read_at IS NULL
                """, authentication.getName());
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/subscriptions")
    public ResponseEntity<?> subscribe(
            @Valid @RequestBody PushSubscriptionRequest request,
            Authentication authentication
    ) {
        if (notificationService.publicKey().isBlank()) {
            return ResponseEntity.status(503).body(Map.of("message", "Browser push is not configured on the server."));
        }
        notificationService.saveSubscription(authentication.getName(),
                request.endpoint(), request.keys().p256dh(), request.keys().auth());
        return ResponseEntity.ok(Map.of("saved", true));
    }

    @DeleteMapping("/subscriptions")
    public ResponseEntity<?> unsubscribe(
            @RequestBody PushSubscriptionRequest request,
            Authentication authentication
    ) {
        notificationService.removeSubscription(authentication.getName(), request.endpoint());
        return ResponseEntity.noContent().build();
    }

    public record PushSubscriptionRequest(
            @NotBlank @Size(max = 2048) String endpoint,
            @NotNull @Valid Keys keys
    ) {
        public record Keys(@NotBlank @Size(max = 255) String p256dh,
                           @NotBlank @Size(max = 255) String auth) {}
    }
}