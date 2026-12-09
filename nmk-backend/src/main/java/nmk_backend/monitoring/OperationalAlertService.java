package nmk_backend.monitoring;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

/** Optional outbound alerts. Disabled unless explicitly configured. */
@Service
public class OperationalAlertService {
    private static final Logger log = LoggerFactory.getLogger(OperationalAlertService.class);
    private static final long ALERT_COOLDOWN_MILLIS = 30_000L;
    private final RestClient restClient;
    private final String webhookUrl;
    private final String webhookToken;
    private final AtomicLong lastAlertAt = new AtomicLong(0L);

    public OperationalAlertService(RestClient.Builder builder,
            @Value("${app.monitoring.alert-webhook-url:}") String webhookUrl,
            @Value("${app.monitoring.alert-webhook-token:}") String webhookToken) {
        this.restClient = builder.build();
        this.webhookUrl = webhookUrl == null ? "" : webhookUrl.trim();
        this.webhookToken = webhookToken == null ? "" : webhookToken.trim();
    }

    @Async("monitoringAlertExecutor")
    public void sendAlert(String event, String severity, String requestId, String method,
            String path, int status, long durationMillis) {
        if (webhookUrl.isBlank()) return;
        long now = System.currentTimeMillis();
        long previous = lastAlertAt.get();
        if (now - previous < ALERT_COOLDOWN_MILLIS || !lastAlertAt.compareAndSet(previous, now)) return;

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("source", "nmk-backend");
        payload.put("event", event);
        payload.put("severity", severity);
        payload.put("requestId", requestId);
        payload.put("method", method);
        payload.put("path", path);
        payload.put("status", status);
        payload.put("durationMs", durationMillis);
        payload.put("occurredAt", Instant.now().toString());
        try {
            restClient.post().uri(webhookUrl).contentType(MediaType.APPLICATION_JSON)
                    .headers(headers -> { if (!webhookToken.isBlank()) headers.setBearerAuth(webhookToken); })
                    .body(payload).retrieve().toBodilessEntity();
        } catch (Exception failure) {
            log.warn("operational_alert_delivery_failed event={} requestId={}", event, requestId, failure);
        }
    }
}