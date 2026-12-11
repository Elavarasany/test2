package nmk_backend.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import nmk_backend.entity.Appointment;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.*;

@Service
public class AppointmentWhatsAppService {
    private static final Logger log = LoggerFactory.getLogger(AppointmentWhatsAppService.class);
    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(java.time.Duration.ofSeconds(10)).build();

    @Value("${app.whatsapp.appointments.enabled:false}") private boolean enabled;
    @Value("${app.whatsapp.api-version:v25.0}") private String apiVersion;
    @Value("${app.whatsapp.phone-number-id:}") private String phoneNumberId;
    @Value("${app.whatsapp.access-token:}") private String accessToken;
    @Value("${app.whatsapp.appointment-template:nmk_appointment_update}") private String templateName;
    @Value("${app.whatsapp.order-template-language:en}") private String language;
    @Value("${app.whatsapp.default-country-code:91}") private String countryCode;

    public AppointmentWhatsAppService(JdbcTemplate jdbc, ObjectMapper mapper) {
        this.jdbc = jdbc;
        this.mapper = mapper;
    }

    @Transactional
    public void enqueueConfirmation(Appointment appointment) {
        String phone = normalizePhone(appointment.getPhone());
        String key = "APPOINTMENT_CONFIRMED:" + appointment.getId();
        jdbc.update("""
            INSERT INTO appointment_whatsapp_outbox
            (appointment_id,event_key,recipient_phone,template_name,template_language,
             parameter_1,parameter_2,parameter_3,parameter_4,status,attempts,next_attempt_at,created_at,updated_at)
            VALUES (?,?,?,?,?,?,?,?,?, 'PENDING',0,NOW(),NOW(),NOW())
            ON DUPLICATE KEY UPDATE event_key=event_key
            """,
            appointment.getId(), key, phone == null ? "" : phone, templateName, language,
            appointment.getCustomerName(), "Confirmed", appointment.getAppointmentDate().toString(),
            appointment.getAppointmentTime().toString());
        if (!appointment.isWhatsappOptIn() || phone == null) {
            jdbc.update("UPDATE appointment_whatsapp_outbox SET status='SKIPPED',last_error=? WHERE event_key=?",
                phone == null ? "Customer mobile number is invalid" : "Customer has not agreed to WhatsApp updates", key);
        }
    }

    @Transactional(readOnly = true)
    public Map<String,Object> status(Long appointmentId) {
        List<Map<String,Object>> notifications = jdbc.query("""
            SELECT status,attempts,provider_message_id,last_error,sent_at,delivered_at,template_name
            FROM appointment_whatsapp_outbox WHERE appointment_id=? ORDER BY id
            """, (rs,n) -> {
                Map<String,Object> row = new LinkedHashMap<>();
                row.put("status",rs.getString(1)); row.put("attempts",rs.getInt(2));
                row.put("providerMessageId",rs.getString(3)); row.put("lastError",rs.getString(4));
                row.put("sentAt",rs.getTimestamp(5)); row.put("deliveredAt",rs.getTimestamp(6));
                row.put("templateName",rs.getString(7)); return row;
            }, appointmentId);
        return Map.of("appointmentId",appointmentId,"notifications",notifications);
    }

    @Transactional
    public void applyWebhookStatus(String messageId, String providerStatus) {
        if (messageId == null || messageId.isBlank()) return;
        String status = switch (providerStatus == null ? "" : providerStatus.toLowerCase(Locale.ROOT)) {
            case "sent" -> "SENT";
            case "delivered" -> "DELIVERED";
            case "read" -> "READ";
            case "failed" -> "FAILED";
            default -> null;
        };
        if (status == null) return;
        if ("DELIVERED".equals(status) || "READ".equals(status)) {
            jdbc.update("UPDATE appointment_whatsapp_outbox SET status=?,delivered_at=COALESCE(delivered_at,NOW()),updated_at=NOW() WHERE provider_message_id=?",status,messageId);
        } else {
            jdbc.update("UPDATE appointment_whatsapp_outbox SET status=?,updated_at=NOW() WHERE provider_message_id=?",status,messageId);
        }
    }

    @Scheduled(fixedDelayString="${app.whatsapp.retry-delay-ms:60000}")
    public void dispatchDue() {
        if (!enabled || blank(phoneNumberId) || blank(accessToken)) return;
        List<Long> ids = jdbc.query("""
            SELECT id FROM appointment_whatsapp_outbox
            WHERE status IN ('PENDING','FAILED') AND attempts<5 AND next_attempt_at<=NOW()
            ORDER BY id LIMIT 20
            """, (rs,n) -> rs.getLong(1));
        for (Long id : ids) {
            if (jdbc.update("""
                UPDATE appointment_whatsapp_outbox SET status='SENDING',attempts=attempts+1,updated_at=NOW()
                WHERE id=? AND status IN ('PENDING','FAILED') AND attempts<5 AND next_attempt_at<=NOW()
                """, id) == 1) sendOne(id);
        }
    }

    private void sendOne(Long id) {
        try {
            Map<String,String> d = jdbc.query("""
                SELECT recipient_phone,template_name,template_language,parameter_1,parameter_2,parameter_3,parameter_4
                FROM appointment_whatsapp_outbox WHERE id=?
                """, rs -> {
                if (!rs.next()) throw new IllegalStateException("Appointment outbox record missing");
                Map<String,String> m = new HashMap<>();
                for (int i=1;i<=7;i++) m.put("v"+i,rs.getString(i));
                return m;
            }, id);
            List<Map<String,Object>> params = new ArrayList<>();
            for (int i=4;i<=7;i++) params.add(Map.of("type","text","text",d.get("v"+i)));
            Map<String,Object> template = Map.of("name",d.get("v2"),"language",Map.of("code",d.get("v3")),
                "components",List.of(Map.of("type","body","parameters",params)));
            Map<String,Object> payload = Map.of("messaging_product","whatsapp","to",d.get("v1"),"type","template","template",template);
            HttpRequest request = HttpRequest.newBuilder(URI.create("https://graph.facebook.com/"+apiVersion+"/"+phoneNumberId+"/messages"))
                .header("Authorization","Bearer "+accessToken).header("Content-Type","application/json")
                .timeout(java.time.Duration.ofSeconds(30))
                .POST(HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(payload))).build();
            HttpResponse<String> response = http.send(request,HttpResponse.BodyHandlers.ofString());
            JsonNode json = mapper.readTree(response.body());
            if (response.statusCode()<200 || response.statusCode()>=300)
                throw new IllegalStateException(json.path("error").path("message").asText("Meta API failed"));
            String wamid = json.path("messages").path(0).path("id").asText("");
            if (wamid.isBlank()) throw new IllegalStateException("Meta response did not include message ID");
            jdbc.update("UPDATE appointment_whatsapp_outbox SET status='SENT',provider_message_id=?,sent_at=NOW(),last_error=NULL,updated_at=NOW() WHERE id=?",wamid,id);
        } catch (Exception e) {
            String message = e.getMessage()==null ? "WhatsApp send failed" : e.getMessage();
            if (message.length()>900) message=message.substring(0,900);
            jdbc.update("""
                UPDATE appointment_whatsapp_outbox SET status='FAILED',last_error=?,
                next_attempt_at=DATE_ADD(NOW(),INTERVAL LEAST(POW(2,attempts),60) MINUTE),updated_at=NOW() WHERE id=?
                """,message,id);
            log.warn("Appointment WhatsApp failed; outboxId={}, exceptionType={}",id,e.getClass().getSimpleName());
        }
    }

    private String normalizePhone(String raw) {
        if (raw==null) return null;
        String digits=raw.replaceAll("[^0-9]","");
        if (digits.length()==10) digits=countryCode+digits;
        return digits.length()>=11 && digits.length()<=15 ? digits : null;
    }
    private static boolean blank(String value) { return value==null || value.isBlank(); }
}
