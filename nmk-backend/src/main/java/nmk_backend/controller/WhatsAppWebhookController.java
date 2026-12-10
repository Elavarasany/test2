package nmk_backend.controller;

import nmk_backend.service.WhatsAppBillService;
import nmk_backend.service.AppointmentWhatsAppService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import jakarta.servlet.http.HttpServletRequest;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

@RestController
@RequestMapping("/api/whatsapp/webhook")
public class WhatsAppWebhookController {
    private final WhatsAppBillService service;
    private final ObjectMapper mapper;
    private final AppointmentWhatsAppService appointmentWhatsAppService;
    @Value("${app.whatsapp.webhook-verify-token:}") private String verifyToken;
    @Value("${app.whatsapp.app-secret:}") private String appSecret;

    @Autowired
    public WhatsAppWebhookController(WhatsAppBillService service, ObjectMapper mapper,
            AppointmentWhatsAppService appointmentWhatsAppService) {
        this.service = service;
        this.mapper = mapper;
        this.appointmentWhatsAppService = appointmentWhatsAppService;
    }

    public WhatsAppWebhookController(WhatsAppBillService service, ObjectMapper mapper) {
        this(service, mapper, null);
    }

    @GetMapping
    public ResponseEntity<String> verify(@RequestParam(name="hub.mode", required=false) String mode,
            @RequestParam(name="hub.verify_token", required=false) String token,
            @RequestParam(name="hub.challenge", required=false) String challenge) {
        if ("subscribe".equals(mode) && verifyToken != null && !verifyToken.isBlank()
                && verifyToken.equals(token) && challenge != null) return ResponseEntity.ok(challenge);
        return ResponseEntity.status(403).body("Verification failed");
    }

    @PostMapping
    public ResponseEntity<Void> receive(HttpServletRequest request, @RequestBody byte[] body,
            @RequestHeader(name="X-Hub-Signature-256", required=false) String signature) throws Exception {
        if (appSecret == null || appSecret.isBlank() || !validSignature(body, signature)) {
            return ResponseEntity.status(401).build();
        }
        JsonNode root = mapper.readTree(body);
        for (JsonNode entry : root.path("entry")) {
            for (JsonNode change : entry.path("changes")) {
                for (JsonNode item : change.path("value").path("statuses")) {
                    String messageId = item.path("id").asText();
                    String status = item.path("status").asText();
                    service.applyWebhookStatus(messageId, status);
                    if (appointmentWhatsAppService != null) {
                        appointmentWhatsAppService.applyWebhookStatus(messageId, status);
                    }
                }
            }
        }
        return ResponseEntity.ok().build();
    }

    private boolean validSignature(byte[] body, String signature) throws Exception {
        if (signature == null || !signature.startsWith("sha256=")) return false;
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(appSecret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        String expected = "sha256=" + HexFormat.of().formatHex(mac.doFinal(body));
        return MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8), signature.getBytes(StandardCharsets.UTF_8));
    }
}
