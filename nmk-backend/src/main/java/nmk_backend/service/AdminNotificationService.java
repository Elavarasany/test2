package nmk_backend.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PostConstruct;
import nl.martijndwars.webpush.Notification;
import nl.martijndwars.webpush.PushService;
import org.apache.http.HttpResponse;
import org.bouncycastle.jce.provider.BouncyCastleProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.scheduling.annotation.Async;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.nio.charset.StandardCharsets;
import java.security.Security;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.List;
import java.util.Map;

@Service
public class AdminNotificationService {
    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper;
    private final String vapidPublicKey;
    private final String vapidPrivateKey;
    private final String vapidSubject;
    private volatile PushService pushService;

    public AdminNotificationService(
            JdbcTemplate jdbcTemplate,
            ObjectMapper objectMapper,
            @Value("${app.notifications.vapid.public-key:}") String vapidPublicKey,
            @Value("${app.notifications.vapid.private-key:}") String vapidPrivateKey,
            @Value("${app.notifications.vapid.subject:mailto:admin@nmkopticals.com}") String vapidSubject
    ) {
        this.jdbcTemplate = jdbcTemplate;
        this.objectMapper = objectMapper;
        this.vapidPublicKey = vapidPublicKey == null ? "" : vapidPublicKey.trim();
        this.vapidPrivateKey = vapidPrivateKey == null ? "" : vapidPrivateKey.trim();
        this.vapidSubject = vapidSubject;
    }

    @PostConstruct
    void initializePush() {
        if (vapidPublicKey.isBlank() || vapidPrivateKey.isBlank()) return;
        try {
            Security.addProvider(new BouncyCastleProvider());
            this.pushService = new PushService(vapidPublicKey, vapidPrivateKey, vapidSubject);
        } catch (Exception exception) {
            throw new IllegalStateException("Web Push VAPID configuration is invalid.", exception);
        }
    }

    public String publicKey() {
        return pushService == null ? "" : vapidPublicKey;
    }

    @Async
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onNotificationEvent(AdminNotificationEvent event) {
        List<String> admins = jdbcTemplate.queryForList(
                "SELECT username FROM admins WHERE enabled = 1 AND UPPER(role) = 'ADMIN'",
                String.class
        );
        for (String username : admins) {
            jdbcTemplate.update("""
                    INSERT INTO admin_notifications
                    (admin_username, notification_type, title, body, target_path, entity_id)
                    VALUES (?, ?, ?, ?, ?, ?)
                    """,
                    username, event.type(), event.title(), event.body(),
                    event.targetPath(), event.entityId()
            );
            sendPush(username, event);
        }
    }

    public void saveSubscription(String username, String endpoint, String p256dh, String auth) {
        String hash = sha256(endpoint);
        jdbcTemplate.update("""
                INSERT INTO admin_push_subscriptions
                (admin_username, endpoint, endpoint_hash, p256dh, auth)
                VALUES (?, ?, ?, ?, ?)
                ON DUPLICATE KEY UPDATE
                  admin_username = VALUES(admin_username),
                  endpoint = VALUES(endpoint),
                  p256dh = VALUES(p256dh),
                  auth = VALUES(auth),
                  updated_at = CURRENT_TIMESTAMP
                """, username, endpoint, hash, p256dh, auth);
    }

    public void removeSubscription(String username, String endpoint) {
        jdbcTemplate.update(
                "DELETE FROM admin_push_subscriptions WHERE admin_username = ? AND endpoint_hash = ?",
                username, sha256(endpoint)
        );
    }

    private void sendPush(String username, AdminNotificationEvent event) {
        PushService sender = pushService;
        if (sender == null) return;
        List<Map<String, Object>> subscriptions = jdbcTemplate.queryForList("""
                SELECT id, endpoint, p256dh, auth
                FROM admin_push_subscriptions
                WHERE admin_username = ?
                """, username);
        String payload;
        try {
            payload = objectMapper.writeValueAsString(Map.of(
                    "title", event.title(),
                    "body", event.body(),
                    "url", event.targetPath(),
                    "tag", event.type().toLowerCase() + "-" + event.entityId()
            ));
        } catch (Exception exception) {
            return;
        }

        for (Map<String, Object> subscription : subscriptions) {
            Long id = ((Number) subscription.get("id")).longValue();
            try {
                Notification notification = new Notification(
                        String.valueOf(subscription.get("endpoint")),
                        String.valueOf(subscription.get("p256dh")),
                        String.valueOf(subscription.get("auth")),
                        payload
                );
                HttpResponse response = sender.send(notification);
                int status = response.getStatusLine().getStatusCode();
                if (status == 404 || status == 410) {
                    jdbcTemplate.update("DELETE FROM admin_push_subscriptions WHERE id = ?", id);
                }
            } catch (Exception exception) {
                // A temporary push-provider failure must not roll back the persisted notification.
            }
        }
    }

    private String sha256(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(digest);
        } catch (Exception exception) {
            throw new IllegalStateException("Unable to fingerprint push endpoint.", exception);
        }
    }
}