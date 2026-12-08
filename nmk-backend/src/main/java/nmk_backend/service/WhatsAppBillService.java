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
                "WhatsApp configuration: enabled={}, phoneNumberConfigured={}, " +
                        "accessTokenConfigured={}, templateName={}, templateLanguage={}, apiVersion={}",
                enabled,
                !isBlank(phoneNumberId),
                !isBlank(accessToken),
                isBlank(templateName) ? "<missing>" : templateName,
                isBlank(templateLanguage) ? "<missing>" : templateLanguage,
                apiVersion
        );
    }

    @Transactional
    public void enqueueForSale(Long saleId, String rawPhone) {
        if (!enabled) return;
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
        String key = phone.length() >= 10 ? phone.substring(phone.length() - 10) : phone;
        Boolean consent = jdbc.query(
                "SELECT opted_in FROM whatsapp_customer_consents WHERE customer_key = ?",
                rs -> rs.next() ? rs.getBoolean(1) : null, key);
        String status = Boolean.TRUE.equals(consent) ? "AWAITING_IMAGE" : "SKIPPED_CONSENT";
        String reason = Boolean.TRUE.equals(consent) ? null : "Customer WhatsApp opt-in is not recorded";
        jdbc.update("""
            INSERT INTO whatsapp_bill_outbox
            (sale_id, recipient_phone, status, last_error, attempts, next_attempt_at, created_at, updated_at)
            VALUES (?, ?, ?, ?, 0, NOW(), NOW(), NOW())
            ON DUPLICATE KEY UPDATE sale_id = sale_id
            """, saleId, phone, status, reason);
    }

    /** Stores the exact browser-rendered POS receipt before the outbox becomes dispatchable. */
    @Transactional
    public boolean attachInvoiceImage(Long saleId, byte[] image, String contentType) {
        if (saleId == null || saleId <= 0) throw new IllegalArgumentException("A valid sale ID is required.");
        if (image == null || image.length == 0 || image.length > 5 * 1024 * 1024) {
            throw new IllegalArgumentException("Invoice image must be between 1 byte and 5 MB.");
        }
        if (!"image/png".equalsIgnoreCase(contentType)) {
            throw new IllegalArgumentException("Only PNG invoice images are accepted.");
        }
        int changed = jdbc.update("""
            UPDATE whatsapp_bill_outbox
            SET invoice_image=?, invoice_image_content_type='image/png',
                status=IF(status='AWAITING_IMAGE','PENDING',status),
                last_error=NULL, next_attempt_at=NOW(), updated_at=NOW()
            WHERE sale_id=? AND status IN ('AWAITING_IMAGE','PENDING')
            """, image, saleId);
        if (changed == 1) return true;
        String currentStatus = jdbc.query(
                "SELECT status FROM whatsapp_bill_outbox WHERE sale_id = ?",
                rs -> rs.next() ? rs.getString(1) : null, saleId);
        // React StrictMode or a manual retry may submit the same receipt twice.
        // Treat an already attached/in-flight/sent image as successful, without resending.
        return currentStatus != null && Set.of("PENDING", "SENDING", "SENT", "DELIVERED", "READ", "FAILED")
                .contains(currentStatus);
    }

    @Transactional
    public Map<String,Object> saveConsent(String rawPhone, boolean optedIn, String source) {
        String phone = normalizePhone(rawPhone);
        if (phone == null) throw new IllegalArgumentException("Enter a valid mobile number with country code.");
        String key = phone.substring(phone.length() - 10);
        String consentSource = source == null || source.isBlank() ? "IN_STORE" : source.trim();
        if (consentSource.length() > 40) throw new IllegalArgumentException("Consent source is too long.");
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

    @Transactional(readOnly = true)
    public Map<String,Object> getStatus(Long saleId) {
        return jdbc.query("""
            SELECT sale_id AS saleId, recipient_phone AS phone, status, provider_message_id AS providerMessageId,
                   attempts, last_error AS lastError, sent_at AS sentAt, delivered_at AS deliveredAt
            FROM whatsapp_bill_outbox WHERE sale_id = ?
            """, rs -> {
                if (!rs.next()) return Map.of("saleId", saleId, "status", "NOT_QUEUED");
                Map<String,Object> m = new LinkedHashMap<>();
                m.put("saleId", rs.getLong("saleId")); m.put("phone", rs.getString("phone"));
                m.put("status", rs.getString("status")); m.put("providerMessageId", rs.getString("providerMessageId"));
                m.put("attempts", rs.getInt("attempts")); m.put("lastError", rs.getString("lastError"));
                m.put("sentAt", rs.getTimestamp("sentAt")); m.put("deliveredAt", rs.getTimestamp("deliveredAt"));
                return m;
            }, saleId);
    }

    @Transactional
    public void retry(Long saleId) {
        int changed = jdbc.update("""
            UPDATE whatsapp_bill_outbox
            SET status = 'PENDING', attempts = 0, next_attempt_at = NOW(), last_error = NULL, updated_at = NOW()
            WHERE sale_id = ? AND status IN ('FAILED', 'SKIPPED_CONSENT')
              AND EXISTS (SELECT 1 FROM whatsapp_customer_consents c WHERE c.customer_key = RIGHT(whatsapp_bill_outbox.recipient_phone, 10) AND c.opted_in = 1)
            """, saleId);
        if (changed == 0) throw new IllegalArgumentException("This bill is not eligible for retry. Check its WhatsApp status and customer consent.");
    }

    @Scheduled(fixedDelayString = "${app.whatsapp.retry-delay-ms:60000}")
    public void dispatchDueBills() {
        if (!enabled || isBlank(phoneNumberId) || isBlank(accessToken) || isBlank(templateName)) return;
        List<Long> ids = jdbc.query("""
            SELECT id FROM whatsapp_bill_outbox
            WHERE status IN ('PENDING','FAILED') AND attempts < 5 AND next_attempt_at <= NOW()
            ORDER BY id ASC LIMIT 10
            """, (rs, row) -> rs.getLong(1));
        for (Long id : ids) {
            int claimed = jdbc.update("""
                UPDATE whatsapp_bill_outbox
                SET status='SENDING', attempts=attempts+1, updated_at=NOW()
                WHERE id=? AND status IN ('PENDING','FAILED') AND attempts < 5 AND next_attempt_at <= NOW()
                """, id);
            if (claimed == 1) sendOne(id);
        }
    }

    private void sendOne(Long outboxId) {
        String stage = "IMAGE_UPLOAD";
        try {
            Map<String,Object> data = jdbc.query("""
                SELECT o.sale_id, o.recipient_phone, o.invoice_image, s.invoice_number, s.customer_name, s.customer_phone,
                       s.cashier_username, s.location_id, s.subtotal, s.discount_amount, s.grand_total,
                       s.balance_due, s.wallet_amount_earned, s.wallet_amount_redeemed, s.created_at
                FROM whatsapp_bill_outbox o JOIN pos_sales s ON s.id=o.sale_id
                WHERE o.id=?
                """, rs -> {
                    if (!rs.next()) throw new IllegalStateException("Invoice sale was not found");
                    Map<String,Object> m = new LinkedHashMap<>();
                    m.put("saleId", rs.getLong("sale_id")); m.put("phone", rs.getString("recipient_phone"));
                    m.put("invoiceImage", rs.getBytes("invoice_image"));
                    m.put("invoice", rs.getString("invoice_number")); m.put("customer", rs.getString("customer_name"));
                    m.put("customerPhone", rs.getString("customer_phone")); m.put("cashier", rs.getString("cashier_username"));
                    m.put("locationId", rs.getLong("location_id"));
                    m.put("subtotal", rs.getBigDecimal("subtotal")); m.put("discount", rs.getBigDecimal("discount_amount"));
                    m.put("total", rs.getBigDecimal("grand_total")); m.put("balance", rs.getBigDecimal("balance_due"));
                    m.put("walletEarned", rs.getBigDecimal("wallet_amount_earned"));
                    m.put("walletRedeemed", rs.getBigDecimal("wallet_amount_redeemed"));
                    m.put("created", rs.getTimestamp("created_at")); return m;
                }, outboxId);
            if (!(data.get("invoiceImage") instanceof byte[] exactReceipt) || exactReceipt.length == 0) {
                throw new IllegalStateException(
                        "Exact POS browser invoice image is missing; refusing to generate a different invoice image."
                );
            }
            byte[] invoiceImage = exactReceipt;
            String mediaId = uploadImage(invoiceImage, String.valueOf(data.get("invoice")) + ".png");
            stage = "TEMPLATE_SEND";
            String wamid = sendInvoiceTemplate(String.valueOf(data.get("phone")), mediaId);
            jdbc.update("""
                UPDATE whatsapp_bill_outbox
                SET status='SENT', provider_message_id=?, sent_at=NOW(), last_error=NULL, updated_at=NOW()
                WHERE id=?
                """, wamid, outboxId);
        } catch (Exception ex) {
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

    /**
     * Renders the complete POS invoice as a high-resolution PNG for the
     * approved WhatsApp IMAGE-header template. All monetary values are read
     * from the persisted sale snapshot; this method never recalculates totals.
     */
    private byte[] buildInvoiceImage(Map<String,Object> sale) throws Exception {
        List<String> lines = new ArrayList<>();
        lines.add("NMK OPTICALS");
        lines.add("SALES INVOICE");
        lines.add("Invoice: " + Objects.toString(sale.get("invoice"), "-"));
        lines.add("Date: " + Objects.toString(sale.get("created"), "-"));
        lines.add("Customer: " + Objects.toString(sale.get("customer"), "Walk-in"));
        lines.add("Mobile: " + Objects.toString(sale.get("customerPhone"), "-"));
        lines.add("Cashier: " + Objects.toString(sale.get("cashier"), "-"));

        Map<String,Object> location = jdbc.query("""
            SELECT code, name, address_snapshot FROM inventory_locations WHERE id=?
            """, rs -> {
                if (!rs.next()) return Map.of();
                Map<String,Object> row = new LinkedHashMap<>();
                row.put("code", rs.getString("code"));
                row.put("name", rs.getString("name"));
                row.put("address", rs.getString("address_snapshot"));
                return row;
            }, sale.get("locationId"));
        lines.add("Store: " + Objects.toString(location.get("name"), "NMK Opticals")
                + " (" + Objects.toString(location.get("code"), "-") + ")");
        if (location.get("address") != null && !String.valueOf(location.get("address")).isBlank()) {
            lines.add("Address: " + location.get("address"));
        }
        lines.add("");
        lines.add("ITEMIZED PURCHASE");
        lines.add("------------------------------------------------------------");

        List<Map<String,Object>> items = jdbc.query("""
            SELECT product_name, variant_name, sku, quantity, unit_price, line_total,
                   prescription_type, lens_type, photochromic, prescription_json
            FROM pos_sale_items WHERE sale_id=? ORDER BY id
            """, (rs, rowNum) -> {
                Map<String,Object> item = new LinkedHashMap<>();
                item.put("product", rs.getString("product_name"));
                item.put("variant", rs.getString("variant_name"));
                item.put("sku", rs.getString("sku"));
                item.put("quantity", rs.getInt("quantity"));
                item.put("unitPrice", rs.getBigDecimal("unit_price"));
                item.put("lineTotal", rs.getBigDecimal("line_total"));
                item.put("prescriptionType", rs.getString("prescription_type"));
                item.put("lensType", rs.getString("lens_type"));
                item.put("photochromic", rs.getObject("photochromic"));
                item.put("prescriptionJson", rs.getString("prescription_json"));
                return item;
            }, sale.get("saleId"));

        int index = 1;
        for (Map<String,Object> item : items) {
            lines.add(index++ + ". " + Objects.toString(item.get("product"), "Product"));
            if (item.get("variant") != null) lines.add("   Variant: " + item.get("variant"));
            if (item.get("sku") != null) lines.add("   SKU: " + item.get("sku"));
            lines.add("   Qty: " + item.get("quantity") + " x " + moneyText(item.get("unitPrice"))
                    + " = " + moneyText(item.get("lineTotal")));
            if (item.get("prescriptionType") != null) lines.add("   Power type: " + item.get("prescriptionType"));
            if (item.get("lensType") != null) lines.add("   Lens type: " + item.get("lensType"));
            if (Boolean.TRUE.equals(item.get("photochromic"))) lines.add("   Photochromic: Yes");
            String prescriptionJson = Objects.toString(item.get("prescriptionJson"), "");
            if (!prescriptionJson.isBlank()) {
                try {
                    JsonNode prescription = mapper.readTree(prescriptionJson);
                    JsonNode safeDetails = mapper.createObjectNode();
                    for (String key : List.of("mode", "imageName", "right", "left", "sameForBothEyes",
                            "hasCylinder", "needsAddition", "coatings")) {
                        if (prescription.has(key)) ((com.fasterxml.jackson.databind.node.ObjectNode) safeDetails).set(key, prescription.get(key));
                    }
                    String printable = safeDetails.toString();
                    if (printable.length() > 1400) printable = printable.substring(0, 1400) + "...";
                    if (!printable.equals("{}")) lines.add("   Prescription / coatings: " + printable);
                } catch (Exception ignored) {
                    lines.add("   Prescription details: recorded");
                }
            }
            lines.add("");
        }

        lines.add("------------------------------------------------------------");
        lines.add("Subtotal: " + moneyText(sale.get("subtotal")));
        lines.add("Discount: -" + moneyText(sale.get("discount")));
        lines.add("Wallet redeemed: -" + moneyText(sale.get("walletRedeemed")));
        lines.add("GRAND TOTAL: " + moneyText(sale.get("total")));
        lines.add("");
        lines.add("PAYMENT BREAKDOWN");
        List<Map<String,Object>> payments = jdbc.query("""
            SELECT payment_method, amount, transaction_reference, tendered_amount, change_amount
            FROM pos_payments WHERE sale_id=? ORDER BY id
            """, (rs, rowNum) -> {
                Map<String,Object> payment = new LinkedHashMap<>();
                payment.put("method", rs.getString("payment_method"));
                payment.put("amount", rs.getBigDecimal("amount"));
                payment.put("reference", rs.getString("transaction_reference"));
                payment.put("tendered", rs.getBigDecimal("tendered_amount"));
                payment.put("change", rs.getBigDecimal("change_amount"));
                return payment;
            }, sale.get("saleId"));
        if (payments.isEmpty()) lines.add("Paid using wallet / no external payment");
        for (Map<String,Object> payment : payments) {
            lines.add(Objects.toString(payment.get("method"), "PAYMENT") + ": " + moneyText(payment.get("amount")));
            if (payment.get("reference") != null) lines.add("   Reference: " + payment.get("reference"));
            if (payment.get("tendered") != null) lines.add("   Cash tendered: " + moneyText(payment.get("tendered"))
                    + " | Change: " + moneyText(payment.get("change")));
        }
        java.math.BigDecimal externalPaid = payments.stream()
                .map(p -> (java.math.BigDecimal) p.get("amount"))
                .filter(Objects::nonNull).reduce(java.math.BigDecimal.ZERO, java.math.BigDecimal::add);
        java.math.BigDecimal walletPaid = sale.get("walletRedeemed") instanceof java.math.BigDecimal amount
                ? amount : java.math.BigDecimal.ZERO;
        lines.add("External payments: " + moneyText(externalPaid));
        lines.add("Paid from wallet: " + moneyText(walletPaid));
        lines.add("Total settled: " + moneyText(externalPaid.add(walletPaid)));
        lines.add("Balance due: " + moneyText(sale.get("balance")));
        lines.add("Wallet earned: " + moneyText(sale.get("walletEarned")));
        lines.add("");
        lines.add("Thank you for choosing NMK Opticals.");
        lines.add("Please contact the store if you have any questions.");

        final int width = 1200;
        final int left = 72;
        final int top = 72;
        final int lineHeight = 38;
        final int maxChars = 76;
        List<String> wrapped = new ArrayList<>();
        for (String line : lines) {
            if (line.isEmpty()) { wrapped.add(""); continue; }
            String remaining = line;
            while (remaining.length() > maxChars) {
                int split = remaining.lastIndexOf(' ', maxChars);
                if (split < 1) split = maxChars;
                wrapped.add(remaining.substring(0, split));
                remaining = remaining.substring(split).stripLeading();
            }
            wrapped.add(remaining);
        }
        int height = Math.max(900, top * 2 + wrapped.size() * lineHeight);
        if (height > 12000) throw new IllegalStateException("Invoice contains too much detail to fit a WhatsApp image.");
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = image.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            g.setColor(Color.WHITE); g.fillRect(0, 0, width, height);
            int y = top;
            for (int i = 0; i < wrapped.size(); i++) {
                String line = wrapped.get(i);
                boolean heading = i == 0 || line.equals("ITEMIZED PURCHASE")
                        || line.equals("PAYMENT BREAKDOWN") || line.startsWith("GRAND TOTAL:");
                g.setFont(new java.awt.Font("SansSerif", heading ? java.awt.Font.BOLD : java.awt.Font.PLAIN,
                        i == 0 ? 42 : heading ? 28 : 23));
                g.setColor(heading ? new Color(3, 6, 19) : new Color(45, 49, 58));
                g.drawString(line, left, y);
                y += lineHeight;
            }
            g.setColor(new Color(3, 6, 19));
            g.fillRect(left, 24, width - left * 2, 8);
        } finally {
            g.dispose();
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        if (!ImageIO.write(image, "png", out)) throw new IllegalStateException("PNG invoice image could not be generated.");
        byte[] bytes = out.toByteArray();
        if (bytes.length > 5 * 1024 * 1024) {
            throw new IllegalStateException("The full invoice image exceeds WhatsApp's 5 MB image limit.");
        }
        return bytes;
    }

    private String uploadImage(byte[] image, String filename) throws Exception {
        String boundary = "----NMKWhatsApp" + UUID.randomUUID().toString().replace("-", "");
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        writePart(body, boundary, "messaging_product", "whatsapp");
        writePart(body, boundary, "type", "image/png");
        body.write(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"file\"; filename=\""
                + filename + "\"\r\nContent-Type: image/png\r\n\r\n").getBytes(StandardCharsets.UTF_8));
        body.write(image);
        body.write("\r\n".getBytes(StandardCharsets.UTF_8));
        body.write(("--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
        HttpRequest req = HttpRequest.newBuilder(URI.create("https://graph.facebook.com/" + apiVersion + "/" + phoneNumberId + "/media"))
                .header("Authorization", "Bearer " + accessToken)
                .header("Content-Type", "multipart/form-data; boundary=" + boundary)
                .timeout(java.time.Duration.ofSeconds(45))
                .POST(HttpRequest.BodyPublishers.ofByteArray(body.toByteArray())).build();
        return requiredText(execute(req), "id");
    }

    private String sendInvoiceTemplate(String to, String mediaId) throws Exception {
        Map<String,Object> image = Map.of("id", mediaId);
        Map<String,Object> headerParameter = Map.of("type", "image", "image", image);
        Map<String,Object> header = Map.of("type", "header", "parameters", List.of(headerParameter));
        Map<String,Object> template = Map.of("name", templateName, "language", Map.of("code", templateLanguage),
                "components", List.of(header));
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

    private String moneyText(Object value) {
        if (value == null) return "INR 0.00";
        if (value instanceof java.math.BigDecimal amount) return "INR " + amount.setScale(2, java.math.RoundingMode.HALF_UP);
        return "INR " + value;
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
        }
    }
}
