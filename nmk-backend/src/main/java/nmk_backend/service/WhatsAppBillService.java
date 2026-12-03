package nmk_backend.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.lowagie.text.Document;
import com.lowagie.text.Font;
import com.lowagie.text.PageSize;
import com.lowagie.text.Paragraph;
import com.lowagie.text.Phrase;
import com.lowagie.text.pdf.PdfPCell;
import com.lowagie.text.pdf.PdfPTable;
import com.lowagie.text.pdf.PdfWriter;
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
        String status = Boolean.TRUE.equals(consent) ? "PENDING" : "SKIPPED_CONSENT";
        String reason = Boolean.TRUE.equals(consent) ? null : "Customer WhatsApp opt-in is not recorded";
        jdbc.update("""
            INSERT INTO whatsapp_bill_outbox
            (sale_id, recipient_phone, status, last_error, attempts, next_attempt_at, created_at, updated_at)
            VALUES (?, ?, ?, ?, 0, NOW(), NOW(), NOW())
            ON DUPLICATE KEY UPDATE sale_id = sale_id
            """, saleId, phone, status, reason);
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
        try {
            Map<String,Object> data = jdbc.query("""
                SELECT o.sale_id, o.recipient_phone, s.invoice_number, s.customer_name, s.subtotal,
                       s.discount_amount, s.grand_total, s.balance_due, s.created_at
                FROM whatsapp_bill_outbox o JOIN pos_sales s ON s.id=o.sale_id
                WHERE o.id=?
                """, rs -> {
                    if (!rs.next()) throw new IllegalStateException("Invoice sale was not found");
                    Map<String,Object> m = new LinkedHashMap<>();
                    m.put("saleId", rs.getLong("sale_id")); m.put("phone", rs.getString("recipient_phone"));
                    m.put("invoice", rs.getString("invoice_number")); m.put("customer", rs.getString("customer_name"));
                    m.put("subtotal", rs.getBigDecimal("subtotal")); m.put("discount", rs.getBigDecimal("discount_amount"));
                    m.put("total", rs.getBigDecimal("grand_total")); m.put("balance", rs.getBigDecimal("balance_due"));
                    m.put("created", rs.getTimestamp("created_at")); return m;
                }, outboxId);
            byte[] pdf = buildInvoice(data);
            String mediaId = uploadPdf(pdf, String.valueOf(data.get("invoice")) + ".pdf");
            String wamid = sendInvoiceTemplate(String.valueOf(data.get("phone")), mediaId,
                    String.valueOf(data.get("invoice")) + ".pdf");
            jdbc.update("""
                UPDATE whatsapp_bill_outbox
                SET status='SENT', provider_message_id=?, sent_at=NOW(), last_error=NULL, updated_at=NOW()
                WHERE id=?
                """, wamid, outboxId);
        } catch (Exception ex) {
            String safe = ex.getMessage() == null ? "WhatsApp delivery failed" : ex.getMessage();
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

    private byte[] buildInvoice(Map<String,Object> sale) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        Document doc = new Document(PageSize.A4, 36, 36, 36, 36);
        PdfWriter.getInstance(doc, out);
        doc.open();
        Font heading = new Font(Font.HELVETICA, 18, Font.BOLD);
        Font normal = new Font(Font.HELVETICA, 10, Font.NORMAL);
        doc.add(new Paragraph("NMK OPTICALS", heading));
        doc.add(new Paragraph("INVOICE: " + sale.get("invoice"), normal));
        doc.add(new Paragraph("Customer: " + Objects.toString(sale.get("customer"), "Walk-in"), normal));
        doc.add(new Paragraph("Date: " + sale.get("created"), normal));
        doc.add(new Paragraph(" ", normal));
        PdfPTable items = new PdfPTable(new float[]{5,1,2,2});
        items.setWidthPercentage(100);
        for (String h : List.of("Product", "Qty", "Unit price", "Amount")) {
            PdfPCell c = new PdfPCell(new Phrase(h, new Font(Font.HELVETICA,10,Font.BOLD)));
            c.setPadding(6); items.addCell(c);
        }
        List<Map<String,Object>> rows = jdbc.query("""
            SELECT product_name, variant_name, quantity, unit_price, line_total
            FROM pos_sale_items WHERE sale_id=? ORDER BY id
            """, (rs, row) -> {
                Map<String,Object> m = new LinkedHashMap<>();
                m.put("product", rs.getString("product_name"));
                m.put("variant", rs.getString("variant_name"));
                m.put("qty", rs.getInt("quantity")); m.put("unit", rs.getBigDecimal("unit_price"));
                m.put("line", rs.getBigDecimal("line_total")); return m;
            }, sale.get("saleId"));
        for (Map<String,Object> row : rows) {
            items.addCell(Objects.toString(row.get("product"), "") + " " + Objects.toString(row.get("variant"), ""));
            items.addCell(String.valueOf(row.get("qty")));
            items.addCell(String.valueOf(row.get("unit")));
            items.addCell(String.valueOf(row.get("line")));
        }
        doc.add(items);
        doc.add(new Paragraph(" ", normal));
        doc.add(new Paragraph("Subtotal: " + sale.get("subtotal"), normal));
        doc.add(new Paragraph("Discount: " + sale.get("discount"), normal));
        doc.add(new Paragraph("Grand total: " + sale.get("total"), new Font(Font.HELVETICA,12,Font.BOLD)));
        doc.add(new Paragraph("Balance due: " + sale.get("balance"), normal));
        doc.add(new Paragraph("Thank you for choosing NMK Opticals.", normal));
        doc.close();
        return out.toByteArray();
    }

    private String uploadPdf(byte[] pdf, String filename) throws Exception {
        String boundary = "----NMKWhatsApp" + UUID.randomUUID().toString().replace("-", "");
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        writePart(body, boundary, "messaging_product", "whatsapp");
        writePart(body, boundary, "type", "application/pdf");
        body.write(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"file\"; filename=\"" + filename + "\"\r\nContent-Type: application/pdf\r\n\r\n").getBytes(StandardCharsets.UTF_8));
        body.write(pdf); body.write("\r\n".getBytes(StandardCharsets.UTF_8));
        body.write(("--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
        HttpRequest req = HttpRequest.newBuilder(URI.create("https://graph.facebook.com/" + apiVersion + "/" + phoneNumberId + "/media"))
                .header("Authorization", "Bearer " + accessToken)
                .header("Content-Type", "multipart/form-data; boundary=" + boundary)
                .timeout(java.time.Duration.ofSeconds(30))
                .POST(HttpRequest.BodyPublishers.ofByteArray(body.toByteArray())).build();
        JsonNode response = execute(req);
        return requiredText(response, "id");
    }

    private String sendInvoiceTemplate(String to, String mediaId, String filename) throws Exception {
        Map<String,Object> document = Map.of("id", mediaId, "filename", filename);
        Map<String,Object> headerParameter = Map.of("type", "document", "document", document);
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

    private JsonNode execute(HttpRequest req) throws Exception {
        HttpResponse<String> response = http.send(req, HttpResponse.BodyHandlers.ofString());
        JsonNode json = mapper.readTree(response.body());
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            String message = json.path("error").path("message").asText("Meta WhatsApp API request failed");
            throw new IllegalStateException("Meta API " + response.statusCode() + ": " + message);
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
