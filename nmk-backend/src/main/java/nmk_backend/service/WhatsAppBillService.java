package nmk_backend.service;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import com.fasterxml.jackson.databind.ObjectMapper;
import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.*;

@Service
public class WhatsAppBillService {
    private static final Logger log = LoggerFactory.getLogger(WhatsAppBillService.class);
    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(java.time.Duration.ofSeconds(10)).build();

    @Value("${app.whatsapp.enabled:false}") private boolean enabled;
    @Value("${app.whatsapp.api-version:v25.0}") private String apiVersion;
    @Value("${app.whatsapp.phone-number-id:}") private String phoneNumberId;
    @Value("${app.whatsapp.access-token:}") private String accessToken;
    @Value("${app.whatsapp.template-name:}") private String templateName;
    @Value("${app.whatsapp.template-language:en_US}") private String templateLanguage;
    @Value("${app.whatsapp.default-country-code:91}") private String defaultCountryCode;
    @Value("${app.whatsapp.provider:meta}") private String provider;
    @Value("${app.whatsapp.waha.base-url:}") private String wahaBaseUrl;
    @Value("${app.whatsapp.waha.api-key:}") private String wahaApiKey;
    @Value("${app.whatsapp.waha.session:default}") private String wahaSession;

    public WhatsAppBillService(JdbcTemplate jdbc, ObjectMapper mapper) {
        this.jdbc = jdbc;
        this.mapper = mapper;
    }

    /**
     * Logs only whether required WhatsApp settings are present.
     * Never logs access tokens, app secrets, or phone-number identifiers.
     */
    @PostConstruct
    public void verifyWhatsAppConfiguration() {
        log.info(
                "WhatsApp configuration: enabled={}, provider={}, providerConfigured={}, templateName={}, templateLanguage={}",
                enabled,
                provider,
                isProviderConfigured(),
                isBlank(templateName) ? "<missing>" : templateName,
                isBlank(templateLanguage) ? "<missing>" : templateLanguage
        );
    }

    @Transactional
    public void enqueueForSale(Long saleId, String rawPhone) {
        // Create a sale-scoped record even while dispatch is disabled. The POS
        // records the customer's YES/NO decision against this exact sale next.
        String phone = normalizePhone(rawPhone);
        if (phone == null) {
            jdbc.update("""
                INSERT INTO whatsapp_bill_outbox
                (sale_id, recipient_phone, status, last_error, created_at, updated_at)
                VALUES (?, '', 'SKIPPED_NO_PHONE', 'No valid customer mobile number was recorded', NOW(), NOW())
                ON DUPLICATE KEY UPDATE sale_id = sale_id
                """, saleId);
            return;
        }
        jdbc.update("""
            INSERT INTO whatsapp_bill_outbox
            (sale_id, recipient_phone, status, last_error, attempts, next_attempt_at, created_at, updated_at)
            VALUES (?, ?, 'SKIPPED_CONSENT', 'Customer did not opt in for automatic invoice delivery', 0, NOW(), NOW(), NOW())
            ON DUPLICATE KEY UPDATE sale_id = sale_id
            """, saleId, phone);
    }

    /** Stores the exact browser-rendered POS receipt before the outbox becomes dispatchable. */
    @Transactional
    public boolean attachInvoiceImage(Long saleId, byte[] image, String contentType) {
        if (saleId == null || saleId <= 0) throw new IllegalArgumentException("A valid sale ID is required.");
        if (image == null || image.length < 8 || image.length > 5 * 1024 * 1024) {
            throw new IllegalArgumentException("Invoice image must be a valid PNG between 8 bytes and 5 MB.");
        }
        if (!isPng(image)) {
            throw new IllegalArgumentException("Invoice image bytes are not a valid PNG; the exact POS receipt was not attached.");
        }
        if (!"image/png".equalsIgnoreCase(contentType)) {
            throw new IllegalArgumentException("Only PNG invoice images are accepted.");
        }
        int changed = jdbc.update("""
            UPDATE whatsapp_bill_outbox
            SET attempts=IF(status='FAILED',0,attempts),
                invoice_image=COALESCE(invoice_image, ?),
                invoice_image_content_type=COALESCE(invoice_image_content_type, 'image/png'),
                status=CASE
                    WHEN status IN ('AWAITING_IMAGE','SKIPPED_CONSENT','FAILED') THEN 'PENDING'
                    ELSE status
                END,
                last_error=NULL, next_attempt_at=NOW(), updated_at=NOW()
            WHERE sale_id=? AND (
                status IN ('AWAITING_IMAGE','PENDING')

            )
            """, image, saleId);
        if (changed == 1) return true;
        Map<String,Object> current = jdbc.query(
                "SELECT status, invoice_image IS NOT NULL AS hasImage FROM whatsapp_bill_outbox WHERE sale_id = ?",
                rs -> {
                    if (!rs.next()) return null;
                    Map<String,Object> state = new LinkedHashMap<>();
                    state.put("status", rs.getString("status"));
                    state.put("hasImage", rs.getBoolean("hasImage"));
                    return state;
                }, saleId);
        if (current == null) return false;
        String currentStatus = String.valueOf(current.get("status"));
        return Set.of("PENDING", "SENDING", "SENT", "DELIVERED", "READ").contains(currentStatus)
                || ("FAILED".equals(currentStatus) && Boolean.TRUE.equals(current.get("hasImage")));
    }

    @Transactional
    public Map<String,Object> saveConsent(String rawPhone, boolean optedIn, String source) {
        return saveConsent(rawPhone, optedIn, source, null);
    }

    @Transactional
    public Map<String,Object> saveConsent(String rawPhone, boolean optedIn, String source, Long saleId) {
        String phone = normalizePhone(rawPhone);
        if (phone == null) throw new IllegalArgumentException("Enter a valid mobile number with country code.");
        String key = phone.substring(phone.length() - 10);
        String consentSource = source == null || source.isBlank() ? "IN_STORE" : source.trim();
        if (consentSource.length() > 40) throw new IllegalArgumentException("Consent source is too long.");
        if (saleId != null && saleId > 0) {
            // A POS YES/NO is a one-sale decision, not a permanent customer
            // marketing preference. Never let an older opt-in authorize this sale.
            int changed = jdbc.update("""
                UPDATE whatsapp_bill_outbox
                SET status=?, last_error=?, next_attempt_at=NOW(), updated_at=NOW()
                WHERE sale_id=? AND RIGHT(recipient_phone,10)=?
                  AND status IN ('SKIPPED_CONSENT','AWAITING_IMAGE')
                """,
                optedIn ? "AWAITING_IMAGE" : "SKIPPED_CONSENT",
                optedIn ? null : "Customer declined WhatsApp invoice delivery for this sale",
                saleId, key);
            if (changed == 0) {
                throw new IllegalArgumentException("The WhatsApp invoice record for this sale was not found.");
            }
            return Map.of("customerKey", key, "phone", phone,
                    "whatsappOptedIn", optedIn, "consentSource", consentSource,
                    "scope", "SALE");
        }

        // Retain the legacy customer-level preference endpoint for callers that
        // explicitly omit saleId; checkout always uses the sale-scoped path.
        jdbc.update("""
            INSERT INTO whatsapp_customer_consents
            (customer_key, phone_e164, opted_in, consent_source, consent_at, updated_at)
            VALUES (?, ?, ?, ?, IF(?, NOW(), NULL), NOW())
            ON DUPLICATE KEY UPDATE
              phone_e164 = VALUES(phone_e164),
              opted_in = VALUES(opted_in),
              consent_source = VALUES(consent_source),
              consent_at = IF(VALUES(opted_in) = 1, COALESCE(consent_at, NOW()), NULL),
              updated_at = NOW()
            """, key, phone, optedIn, consentSource, optedIn);
        return Map.of("customerKey", key, "phone", phone, "whatsappOptedIn", optedIn, "consentSource", consentSource);
    }

    @Transactional
    public Map<String,Object> getStatus(Long saleId) {
        // Status is sale-scoped; never promote an old sale from a customer-wide opt-in.
        return jdbc.query("""
            SELECT sale_id AS saleId, recipient_phone AS phone, status,
                   invoice_image IS NOT NULL AS imageAttached,
                   provider_message_id AS providerMessageId,
                   attempts, last_error AS lastError, sent_at AS sentAt, delivered_at AS deliveredAt
            FROM whatsapp_bill_outbox WHERE sale_id = ?
            """, rs -> {
                if (!rs.next()) return Map.of("saleId", saleId, "status", "NOT_QUEUED");
                Map<String,Object> m = new LinkedHashMap<>();
                m.put("saleId", rs.getLong("saleId")); m.put("phone", rs.getString("phone"));
                m.put("status", rs.getString("status")); m.put("imageAttached", rs.getBoolean("imageAttached")); m.put("providerMessageId", rs.getString("providerMessageId"));
                m.put("attempts", rs.getInt("attempts")); m.put("lastError", rs.getString("lastError"));
                m.put("sentAt", rs.getTimestamp("sentAt")); m.put("deliveredAt", rs.getTimestamp("deliveredAt"));
                return m;
            }, saleId);
    }

    /**
     * Prepares one historical sale for an explicit resend. This operation is
     * restricted to the sale ID and phone loaded from that sale by PosController.
     */
    @Transactional
    public String prepareResend(Long saleId, String rawPhone) {
        if (saleId == null || saleId <= 0) throw new IllegalArgumentException("A valid sale ID is required.");
        String phone = normalizePhone(rawPhone);
        if (phone == null) throw new IllegalArgumentException("This sale has no valid WhatsApp mobile number.");
        Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM whatsapp_bill_outbox WHERE sale_id=?",
                Integer.class, saleId);
        if (count == null || count == 0) {
            jdbc.update("""
                INSERT INTO whatsapp_bill_outbox
                (sale_id, recipient_phone, status, last_error, attempts, next_attempt_at, created_at, updated_at)
                VALUES (?, ?, 'AWAITING_IMAGE', NULL, 0, NOW(), NOW(), NOW())
                """, saleId, phone);
            return "AWAITING_IMAGE";
        }
        int changed = jdbc.update("""
            UPDATE whatsapp_bill_outbox
            SET recipient_phone=?, status='AWAITING_IMAGE',
                invoice_image=NULL, invoice_image_content_type=NULL,
                attempts=0, next_attempt_at=NOW(), last_error=NULL,
                provider_message_id=NULL, sent_at=NULL, delivered_at=NULL, updated_at=NOW()
            WHERE sale_id=? AND status <> 'SENDING'
            """, phone, saleId);
        if (changed == 0) {
            throw new IllegalArgumentException("This invoice is already being sent. Refresh its WhatsApp status before retrying.");
        }
        return "AWAITING_IMAGE";
    }

    @Transactional
    public String retry(Long saleId) {
        return retry(saleId, false);
    }

    /**
     * A cashier may resend one specific invoice when the customer has explicitly
     * requested that invoice. This is a one-time, sale-scoped instruction and
     * must not alter the customer's persistent WhatsApp opt-in preference.
     */
    @Transactional
    public String retry(Long saleId, boolean customerRequestedThisInvoice) {
        Map<String, Object> bill = jdbc.query("""
            SELECT status, recipient_phone,
                   EXISTS (
                       SELECT 1 FROM whatsapp_customer_consents c
                       WHERE c.customer_key = RIGHT(whatsapp_bill_outbox.recipient_phone, 10)
                         AND c.opted_in = 1
                   ) AS optedIn
            FROM whatsapp_bill_outbox
            WHERE sale_id = ?
            """, rs -> {
                if (!rs.next()) return null;
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("status", rs.getString("status"));
                row.put("optedIn", rs.getBoolean("optedIn"));
                return row;
            }, saleId);

        if (bill == null) {
            throw new IllegalArgumentException("No WhatsApp invoice record exists for this sale.");
        }
        if (!Boolean.TRUE.equals(bill.get("optedIn")) && !customerRequestedThisInvoice) {
            throw new IllegalArgumentException(
                    "The customer has not opted in. Confirm that the customer specifically requested this invoice before resending."
            );
        }

        String currentStatus = String.valueOf(bill.get("status"));
        if (!List.of("FAILED", "SKIPPED_CONSENT", "SENT", "DELIVERED", "READ").contains(currentStatus)) {
            throw new IllegalArgumentException(
                    "This invoice cannot be resent while its WhatsApp status is " + currentStatus + "."
            );
        }

        int changed = jdbc.update("""
            UPDATE whatsapp_bill_outbox
            SET status = 'AWAITING_IMAGE',
                invoice_image = NULL, invoice_image_content_type = NULL,
                attempts = 0, next_attempt_at = NOW(), last_error = NULL,
                provider_message_id = NULL, sent_at = NULL, delivered_at = NULL, updated_at = NOW()
            WHERE sale_id = ? AND status IN ('FAILED', 'SKIPPED_CONSENT', 'SENT', 'DELIVERED', 'READ')
            """, saleId);
        if (changed == 0) {
            throw new IllegalArgumentException("The invoice status changed. Refresh its WhatsApp status and try again.");
        }
        return jdbc.queryForObject(
                "SELECT status FROM whatsapp_bill_outbox WHERE sale_id = ?",
                String.class, saleId
        );
    }

    @Scheduled(fixedDelayString = "${app.whatsapp.retry-delay-ms:15000}")
    public void dispatchDueBills() {
        // Production dispatcher: only image-backed PENDING rows are eligible.
        // Checkout NO rows remain SKIPPED_CONSENT; YES rows become PENDING only
        // after the exact POS-rendered PNG is attached. Explicit resends follow
        // the same one-sale path and never change customer marketing consent.
        if (!enabled || !isProviderConfigured()) {
            log.warn("WhatsApp dispatcher is paused: enabled={}, provider={}, providerConfigured={}",
                    enabled, provider, isProviderConfigured());
            return;
        }
        List<Long> ids = jdbc.query("""
            SELECT id FROM whatsapp_bill_outbox
            WHERE status='PENDING' AND attempts=0 AND next_attempt_at <= NOW()
              AND invoice_image IS NOT NULL
              AND invoice_image_content_type='image/png'
            ORDER BY id ASC LIMIT 20
            """, (rs, row) -> rs.getLong(1));
        if (!ids.isEmpty()) {
            log.info("WhatsApp dispatcher found {} eligible invoice outbox row(s)", ids.size());
        }
        for (Long id : ids) {
            int claimed = jdbc.update("""
                UPDATE whatsapp_bill_outbox
                SET status='SENDING', attempts=attempts+1, updated_at=NOW()
                WHERE id=? AND status='PENDING' AND attempts=0
                  AND next_attempt_at <= NOW()
                  AND invoice_image IS NOT NULL
                  AND invoice_image_content_type='image/png'
                """, id);
            if (claimed == 1) {
                log.info("WhatsApp dispatcher claimed invoice outboxId={}", id);
                sendOne(id);
            } else {
                log.info("WhatsApp dispatcher skipped already-changed invoice outboxId={}", id);
            }
        }
    }

    private void sendOne(Long outboxId) {
        String stage = "IMAGE_UPLOAD";
        long startedAt = System.nanoTime();
        log.info("WhatsApp invoice send started: outboxId={}, provider={}", outboxId, provider);
        try {
            Map<String,Object> data = jdbc.query("""
                SELECT o.recipient_phone, o.invoice_image, s.invoice_number
                FROM whatsapp_bill_outbox o
                JOIN pos_sales s ON s.id = o.sale_id
                WHERE o.id=?
                """, rs -> {
                    if (!rs.next()) throw new IllegalStateException("WhatsApp invoice outbox record was not found");
                    Map<String,Object> m = new LinkedHashMap<>();
                    m.put("phone", rs.getString("recipient_phone"));
                    m.put("invoiceImage", rs.getBytes("invoice_image"));
                    m.put("invoiceNumber", rs.getString("invoice_number"));
                    return m;
                }, outboxId);
            if (!(data.get("invoiceImage") instanceof byte[] exactReceipt) || exactReceipt.length == 0) {
                throw new IllegalStateException(
                        "Exact POS browser invoice image is missing; refusing to generate a different invoice image."
                );
            }
            byte[] invoiceImage = exactReceipt;
            String wamid;
            if (isWahaProvider()) {
                stage = "WAHA_SEND";
                wamid = sendWahaInvoiceImage(String.valueOf(data.get("phone")), invoiceImage,
                        String.valueOf(data.get("invoiceNumber")));
            } else {
                String mediaId = uploadImage(invoiceImage);
                stage = "TEMPLATE_SEND";
                wamid = sendInvoiceTemplate(String.valueOf(data.get("phone")), mediaId,
                        String.valueOf(data.get("invoiceNumber")));
            }
            jdbc.update("""
                UPDATE whatsapp_bill_outbox
                SET status='SENT', provider_message_id=?, sent_at=NOW(), last_error=NULL, updated_at=NOW()
                WHERE id=?
                """, wamid, outboxId);
            log.info("WhatsApp invoice send accepted: outboxId={}, provider={}, durationMs={}",
                    outboxId, provider, (System.nanoTime() - startedAt) / 1_000_000);
        } catch (Exception ex) {
            log.error("WhatsApp invoice send failed: outboxId={}, provider={}, stage={}, durationMs={}, errorType={}, message={}",
                    outboxId, provider, stage, (System.nanoTime() - startedAt) / 1_000_000,
                    ex.getClass().getSimpleName(), ex.getMessage());
            String safe = stage + "_FAILED: " +
                    (ex.getMessage() == null ? "WhatsApp delivery failed" : ex.getMessage());
            if (safe.length() > 1000) safe = safe.substring(0,1000);
            jdbc.update("""
                UPDATE whatsapp_bill_outbox
                SET status='FAILED',
                    last_error=?,
                    next_attempt_at=DATE_ADD(NOW(), INTERVAL LEAST(POW(2, attempts), 60) MINUTE),
                    updated_at=NOW()
                WHERE id=?
                """, safe, outboxId);
        }
    }

    private boolean isWahaProvider() {
        return "waha".equalsIgnoreCase(provider);
    }

    private boolean isProviderConfigured() {
        if (isWahaProvider()) {
            return !isBlank(wahaBaseUrl) && !isBlank(wahaApiKey) && !isBlank(wahaSession);
        }
        if ("meta".equalsIgnoreCase(provider)) {
            return !isBlank(phoneNumberId) && !isBlank(accessToken) && !isBlank(templateName);
        }
        log.error("Unsupported WhatsApp POS provider configured; dispatch is disabled.");
        return false;
    }

    /**
     * Sends the exact PNG captured by the POS through WAHA. WAHA is an
     * unofficial WhatsApp Web automation provider; it is opt-in only and
     * remains selectable rather than replacing Meta globally.
     */
    private String sendWahaInvoiceImage(String to, byte[] image, String invoiceNumber) throws Exception {
        if (!isPng(image)) throw new IllegalArgumentException("Refusing to send an invalid invoice PNG.");
        if (isBlank(invoiceNumber)) throw new IllegalStateException("POS invoice number is missing.");
        String baseUrl = wahaBaseUrl.trim().replaceAll("/+$", "");
        URI endpoint = URI.create(baseUrl + "/api/sendImage");
        String chatId = to.replaceAll("[^0-9]", "") + "@c.us";
        String filename = invoiceNumber.replaceAll("[^A-Za-z0-9._-]", "_") + ".png";
        Map<String,Object> file = Map.of("mimetype", "image/png", "filename", filename,
                "data", Base64.getEncoder().encodeToString(image));
        Map<String,Object> payload = Map.of("session", wahaSession, "chatId", chatId, "file", file,
                "caption", "NMK OPTICALS - Invoice " + invoiceNumber);
        HttpRequest request = HttpRequest.newBuilder(endpoint)
                .header("X-Api-Key", wahaApiKey)
                .header("Content-Type", "application/json")
                .timeout(java.time.Duration.ofSeconds(60))
                .POST(HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(payload))).build();
        long requestStartedAt = System.nanoTime();
        log.info("WAHA invoice HTTP request starting: sessionConfigured={}, imageBytes={}, requestBytes={}, timeoutSeconds=60",
                !isBlank(wahaSession), image.length, mapper.writeValueAsBytes(payload).length);
        HttpResponse<String> response;
        try {
            response = http.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        } catch (java.net.http.HttpTimeoutException ex) {
            log.error("WAHA invoice HTTP request timed out after {} ms",
                    (System.nanoTime() - requestStartedAt) / 1_000_000);
            throw new IllegalStateException("WAHA request timed out after 60 seconds; provider acceptance is unknown.", ex);
        } catch (java.net.ConnectException ex) {
            log.error("WAHA invoice HTTP connection failed after {} ms: {}",
                    (System.nanoTime() - requestStartedAt) / 1_000_000, ex.getMessage());
            throw new IllegalStateException("Could not connect to WAHA service; provider acceptance is unknown.", ex);
        }
        String responseBody = response.body() == null ? "" : response.body().trim();
        log.info("WAHA invoice HTTP response received: status={}, durationMs={}, contentType={}",
                response.statusCode(), (System.nanoTime() - requestStartedAt) / 1_000_000,
                response.headers().firstValue("Content-Type").orElse("unknown"));
        String contentType = response.headers().firstValue("Content-Type").orElse("unknown");
        int httpStatus = response.statusCode();

        // Check HTTP status before JSON parsing: reverse proxies and platform gateways
        // commonly return HTML error pages, which must not hide the real HTTP failure.
        if (httpStatus < 200 || httpStatus >= 300) {
            String excerpt = responseBody.replaceAll("\\s+", " ");
            if (excerpt.length() > 240) excerpt = excerpt.substring(0, 240) + "...";
            throw new IllegalStateException("WAHA HTTP " + httpStatus + " (Content-Type: "
                    + contentType + "): " + (excerpt.isBlank() ? "empty response body" : excerpt));
        }

        JsonNode json;
        try {
            json = mapper.readTree(responseBody);
        } catch (Exception parseError) {
            String excerpt = responseBody.replaceAll("\\s+", " ");
            if (excerpt.length() > 240) excerpt = excerpt.substring(0, 240) + "...";
            throw new IllegalStateException("WAHA returned HTTP " + httpStatus
                    + " with non-JSON response (Content-Type: " + contentType + "): "
                    + (excerpt.isBlank() ? "empty response body" : excerpt), parseError);
        }
        if (json == null || !json.isObject()) {
            throw new IllegalStateException("WAHA returned HTTP " + httpStatus
                    + " with an unexpected JSON response type.");
        }
        // WAHA sendImage returns the WhatsApp message key under "key.id".
        // Keep the real provider ID so later status reconciliation can match it.
        JsonNode key = json.path("key");
        JsonNode id = json.path("id");
        String messageId = key.path("id").asText("");
        if (isBlank(messageId)) {
            messageId = id.isTextual() ? id.asText()
                    : id.path("_serialized").asText(id.path("id").asText(""));
        }
        if (isBlank(messageId)) {
            throw new IllegalStateException("WAHA accepted the request but returned no message ID.");
        }
        return messageId;
    }

    private String uploadImage(byte[] image) throws Exception {
        if (!isPng(image)) {
            throw new IllegalArgumentException("Refusing to upload invoice bytes that are not a PNG.");
        }
        String boundary = "----NMKWhatsApp" + UUID.randomUUID().toString().replace("-", "");
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        // WhatsApp Cloud API media upload requires messaging_product, type, and the binary file.
        writePart(body, boundary, "messaging_product", "whatsapp");
        writePart(body, boundary, "type", "image/png");
        body.write(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"file\"; filename=\"invoice.png\"\r\n"
                + "Content-Type: image/png\r\n\r\n").getBytes(StandardCharsets.UTF_8));
        body.write(image);
        body.write("\r\n".getBytes(StandardCharsets.UTF_8));
        body.write(("--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
        byte[] requestBody = body.toByteArray();
        log.info("Uploading exact POS invoice image to WhatsApp: imageBytes={}, requestBytes={}, width={}, height={}, format=PNG",
                image.length, requestBody.length, readUnsignedInt(image, 16), readUnsignedInt(image, 20));
        HttpRequest req = HttpRequest.newBuilder(URI.create("https://graph.facebook.com/" + apiVersion + "/" + phoneNumberId + "/media"))
                .header("Authorization", "Bearer " + accessToken)
                .header("Content-Type", "multipart/form-data; boundary=" + boundary)
                .timeout(java.time.Duration.ofSeconds(45))
                .POST(HttpRequest.BodyPublishers.ofByteArray(requestBody)).build();
        return requiredText(execute(req), "id");
    }

    static boolean isPng(byte[] image) {
        if (image == null || image.length < 8
                || (image[0] & 0xFF) != 0x89
                || image[1] != 0x50 || image[2] != 0x4E || image[3] != 0x47
                || image[4] != 0x0D || image[5] != 0x0A
                || image[6] != 0x1A || image[7] != 0x0A
                || !hasValidPngChunks(image)) {
            return false;
        }
        // Decode after validating chunk boundaries and CRCs. A signature-only
        // check (or a decoder that tolerates bad CRCs) can let corrupt bytes
        // through to Meta's media endpoint.
        try {
            BufferedImage decoded = ImageIO.read(new java.io.ByteArrayInputStream(image));
            return decoded != null && decoded.getWidth() > 0 && decoded.getHeight() > 0;
        } catch (java.io.IOException | RuntimeException ex) {
            return false;
        }
    }

    private static boolean hasValidPngChunks(byte[] image) {
        java.util.zip.CRC32 crc = new java.util.zip.CRC32();
        int offset = 8;
        boolean headerSeen = false;
        boolean imageDataSeen = false;

        while (offset <= image.length - 12) {
            long chunkLength = ((image[offset] & 0xFFL) << 24)
                    | ((image[offset + 1] & 0xFFL) << 16)
                    | ((image[offset + 2] & 0xFFL) << 8)
                    | (image[offset + 3] & 0xFFL);
            if (chunkLength > image.length - offset - 12L) return false;

            int typeOffset = offset + 4;
            boolean isHeader = chunkTypeEquals(image, typeOffset, "IHDR");
            boolean isImageData = chunkTypeEquals(image, typeOffset, "IDAT");
            boolean isEnd = chunkTypeEquals(image, typeOffset, "IEND");

            if (!headerSeen) {
                if (!isHeader || chunkLength != 13) return false;
                long width = readUnsignedInt(image, typeOffset + 4);
                long height = readUnsignedInt(image, typeOffset + 8);
                // The browser uploads a normalized 1000×1600 invoice PNG.
                // Bound decoded dimensions to reject unexpectedly large payloads.
                if (width < 1 || height < 1 || width > 4000 || height > 24000
                        || width * height > 30_000_000L) return false;
                headerSeen = true;
            } else if (isHeader) {
                return false;
            }

            if (isImageData) imageDataSeen = true;
            if (isEnd && (!imageDataSeen || chunkLength != 0)) return false;

            crc.reset();
            crc.update(image, typeOffset, 4 + (int) chunkLength);
            int crcOffset = typeOffset + 4 + (int) chunkLength;
            long storedCrc = ((image[crcOffset] & 0xFFL) << 24)
                    | ((image[crcOffset + 1] & 0xFFL) << 16)
                    | ((image[crcOffset + 2] & 0xFFL) << 8)
                    | (image[crcOffset + 3] & 0xFFL);
            if (crc.getValue() != storedCrc) return false;

            offset = crcOffset + 4;
            if (isEnd) return offset == image.length;
        }
        return false;
    }

    private static long readUnsignedInt(byte[] image, int offset) {
        return ((image[offset] & 0xFFL) << 24)
                | ((image[offset + 1] & 0xFFL) << 16)
                | ((image[offset + 2] & 0xFFL) << 8)
                | (image[offset + 3] & 0xFFL);
    }

    private static boolean chunkTypeEquals(byte[] image, int offset, String type) {
        return image[offset] == type.charAt(0)
                && image[offset + 1] == type.charAt(1)
                && image[offset + 2] == type.charAt(2)
                && image[offset + 3] == type.charAt(3);
    }

    private String sendInvoiceTemplate(String to, String mediaId, String invoiceNumber) throws Exception {
        if (isBlank(invoiceNumber)) {
            throw new IllegalStateException("POS invoice number is missing; refusing to send an incomplete invoice template.");
        }
        Map<String,Object> image = Map.of("id", mediaId);
        Map<String,Object> headerParameter = Map.of("type", "image", "image", image);
        Map<String,Object> header = Map.of("type", "header", "parameters", List.of(headerParameter));
        Map<String,Object> bodyParameter = Map.of("type", "text", "text", invoiceNumber);
        Map<String,Object> body = Map.of("type", "body", "parameters", List.of(bodyParameter));
        Map<String,Object> template = Map.of("name", templateName, "language", Map.of("code", templateLanguage),
                "components", List.of(header, body));
        Map<String,Object> message = Map.of("messaging_product", "whatsapp", "to", to,
                "type", "template", "template", template);
        HttpRequest req = HttpRequest.newBuilder(URI.create("https://graph.facebook.com/" + apiVersion + "/" + phoneNumberId + "/messages"))
                .header("Authorization", "Bearer " + accessToken).header("Content-Type", "application/json")
                .timeout(java.time.Duration.ofSeconds(30))
                .POST(HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(message))).build();
        JsonNode response = execute(req);
        JsonNode messages = response.path("messages");
        if (!messages.isArray() || messages.isEmpty()) throw new IllegalStateException("Meta did not return a WhatsApp message ID");
        return requiredText(messages.get(0), "id");
    }

    private JsonNode execute(HttpRequest req) throws Exception {
        HttpResponse<String> response =
                http.send(req, HttpResponse.BodyHandlers.ofString());

        JsonNode json = mapper.readTree(response.body());

        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            JsonNode error = json.path("error");

            String message = error.path("message")
                    .asText("Meta WhatsApp API request failed");

            String code = error.path("code").asText("unknown");
            String subcode = error.path("error_subcode").asText("unknown");
            String type = error.path("type").asText("unknown");
            String traceId = error.path("fbtrace_id").asText("unknown");
            String details = error.path("error_data").path("details").asText("");
            String userTitle = error.path("error_user_title").asText("");
            String userMessage = error.path("error_user_msg").asText("");
            String errorData = error.path("error_data").isMissingNode()
                    || error.path("error_data").isNull()
                    ? "" : error.path("error_data").toString();

            throw new IllegalStateException(
                    "Meta API " + response.statusCode()
                            + ": " + message
                            + " | code=" + code
                            + " | subcode=" + subcode
                            + " | type=" + type
                            + " | details=" + details
                            + " | user_title=" + userTitle
                            + " | user_message=" + userMessage
                            + " | error_data=" + errorData
                            + " | fbtrace_id=" + traceId
            );
        }

        return json;
    }


    private static void writePart(ByteArrayOutputStream out, String boundary, String name, String value) throws Exception {
        out.write(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"" + name + "\"\r\n\r\n" + value + "\r\n").getBytes(StandardCharsets.UTF_8));
    }
    private static String requiredText(JsonNode node, String field) {
        String value = node.path(field).asText();
        if (value == null || value.isBlank() || "null".equals(value)) throw new IllegalStateException("Meta response did not include " + field);
        return value;
    }
    private String normalizePhone(String raw) {
        if (raw == null) return null;
        String digits = raw.replaceAll("[^0-9]", "");
        if (digits.length() == 10) digits = defaultCountryCode + digits;
        if (digits.length() < 11 || digits.length() > 15) return null;
        return digits;
    }
    private static boolean isBlank(String value) { return value == null || value.isBlank(); }

    @Transactional
    public void applyWebhookStatus(String messageId, String status) {
        if (messageId == null || messageId.isBlank()) return;
        String normalized = switch (status == null ? "" : status.toLowerCase(Locale.ROOT)) {
            case "delivered" -> "DELIVERED";
            case "read" -> "READ";
            case "failed" -> "FAILED";
            default -> null;
        };
        if (normalized != null) {
            jdbc.update("UPDATE whatsapp_bill_outbox SET status=?, delivered_at=IF(? IN ('DELIVERED','READ'), NOW(), delivered_at), updated_at=NOW() WHERE provider_message_id=?",
                    normalized, normalized, messageId);
            jdbc.update("UPDATE online_order_whatsapp_outbox SET status=?, delivered_at=IF(? IN ('DELIVERED','READ'), NOW(), delivered_at), updated_at=NOW() WHERE provider_message_id=?",
                    normalized, normalized, messageId);
        }
    }
}
