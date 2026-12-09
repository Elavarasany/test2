package nmk_backend.service;

import nmk_backend.entity.Admin;
import nmk_backend.repository.AdminRepository;
import nmk_backend.service.InventoryService;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.math.BigDecimal;
import java.util.*;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

@Service
public class DirectSupplierReturnService {
    private final JdbcTemplate db;
    private final AdminRepository admins;
    private final InventoryService inventory;

    public DirectSupplierReturnService(JdbcTemplate db, AdminRepository admins, InventoryService inventory) {
        this.db = db; this.admins = admins; this.inventory = inventory;
    }

    @Transactional
    public Map<String,Object> create(Map<String,Object> request, String username) {
        long receiptId = positive(request.get("directGoodsReceiptId"), "directGoodsReceiptId");
        String reason = required(request.get("reason"), "reason", 500);
        String key = required(request.get("idempotencyKey"), "idempotencyKey", 100);
        Admin actor = admins.findByUsername(username)
                .orElseThrow(() -> new IllegalArgumentException("Admin account was not found"));
        Object raw = request.get("items");
        if (!(raw instanceof List<?> items) || items.isEmpty()) throw new IllegalArgumentException("At least one return line is required");
        String fingerprint = returnFingerprint(receiptId, reason, items);
        var prior = db.queryForList("SELECT id,request_fingerprint AS requestFingerprint,created_by_username AS createdByUsername FROM direct_supplier_returns WHERE idempotency_key=?", key);
        if (!prior.isEmpty()) return replayReturn(prior.get(0), fingerprint, actor.getUsername());
        var receipts = db.queryForList("SELECT * FROM direct_goods_receipts WHERE id=? FOR UPDATE", receiptId);
        if (receipts.isEmpty()) throw new IllegalArgumentException("Goods receipt was not found");
        Map<String,Object> receipt = receipts.get(0);
        if (!"CONFIRMED".equals(receipt.get("status"))) throw new IllegalArgumentException("Only a confirmed GRN can be returned");
        // Recheck after locking the GRN: concurrent retries for this receipt serialize here.
        prior = db.queryForList("SELECT id,request_fingerprint AS requestFingerprint,created_by_username AS createdByUsername FROM direct_supplier_returns WHERE idempotency_key=?", key);
        if (!prior.isEmpty()) return replayReturn(prior.get(0), fingerprint, actor.getUsername());
        Set<Long> seen = new HashSet<>();
        String number = "SRET-" + UUID.randomUUID().toString().substring(0,12).toUpperCase(Locale.ROOT);
        long supplierId = ((Number)receipt.get("supplier_id")).longValue();
        long locationId = ((Number)receipt.get("location_id")).longValue();
        db.update("INSERT INTO direct_supplier_returns(return_number,direct_goods_receipt_id,supplier_id,location_id,reason,idempotency_key,request_fingerprint,created_by_username) VALUES(?,?,?,?,?,?,?,?)",
                number, receiptId, supplierId, locationId, reason, key, fingerprint, actor.getUsername());
        long returnId = db.queryForObject("SELECT id FROM direct_supplier_returns WHERE idempotency_key=?", Long.class, key);
        for (Object rawItem : items) {
            if (!(rawItem instanceof Map<?,?> item)) throw new IllegalArgumentException("Invalid supplier return line");
            long variantId = positive(item.get("variantId"), "variantId");
            int quantity = quantity(item.get("quantity"));
            if (quantity < 1 || !seen.add(variantId)) throw new IllegalArgumentException("Return quantities must be positive and variants cannot repeat");
            Integer accepted = db.queryForObject("SELECT COALESCE(SUM(accepted_quantity),0) FROM direct_goods_receipt_items WHERE receipt_id=? AND variant_id=?",
                    Integer.class, receiptId, variantId);
            Integer returned = db.queryForObject("SELECT COALESCE(SUM(i.quantity),0) FROM direct_supplier_return_items i JOIN direct_supplier_returns r ON r.id=i.return_id WHERE r.direct_goods_receipt_id=? AND i.variant_id=? AND r.status='CONFIRMED'",
                    Integer.class, receiptId, variantId);
            int returnable = (accepted == null ? 0 : accepted) - (returned == null ? 0 : returned);
            if (quantity > returnable) throw new IllegalArgumentException("Return quantity exceeds accepted GRN quantity not previously returned for variant " + variantId);
            BigDecimal unitCost = db.queryForObject("SELECT COALESCE(MAX(unit_cost),0) FROM direct_goods_receipt_items WHERE receipt_id=? AND variant_id=?",
                    BigDecimal.class, receiptId, variantId);
            db.update("INSERT INTO direct_supplier_return_items(return_id,variant_id,quantity,unit_cost) VALUES(?,?,?,?)",
                    returnId, variantId, quantity, unitCost == null ? BigDecimal.ZERO : unitCost);
        }
        var lines = db.queryForList("SELECT * FROM direct_supplier_return_items WHERE return_id=? ORDER BY id", returnId);
        for (var line : lines) {
            inventory.returnStockToSupplierByAdmin(locationId, ((Number)line.get("variant_id")).longValue(),
                    ((Number)line.get("quantity")).intValue(), "DRET:" + key + ":" + line.get("id"),
                    actor.getId(), reason, returnId);
        }
        return detail(returnId);
    }

    @Transactional(readOnly = true)
    public Long getReceiptLocation(long receiptId) {
        List<Map<String,Object>> rows = db.queryForList("SELECT location_id FROM direct_goods_receipts WHERE id=?", receiptId);
        if (rows.isEmpty()) throw new IllegalArgumentException("Goods receipt was not found");
        return ((Number) rows.get(0).get("location_id")).longValue();
    }

    @Transactional(readOnly = true)
    public List<Map<String,Object>> list(long locationId) {
        return db.queryForList("SELECT r.id,r.return_number AS returnNumber,r.supplier_id AS supplierId,r.reason,r.created_at AS createdAt,s.name AS supplierName,g.receipt_number AS receiptNumber FROM direct_supplier_returns r JOIN suppliers s ON s.id=r.supplier_id JOIN direct_goods_receipts g ON g.id=r.direct_goods_receipt_id WHERE r.location_id=? ORDER BY r.created_at DESC LIMIT 100", locationId);
    }

    @Transactional(readOnly = true)
    public Map<String,Object> detail(long id) {
        var rows = db.queryForList("SELECT r.id,r.return_number AS returnNumber,r.direct_goods_receipt_id AS directGoodsReceiptId,r.supplier_id AS supplierId,s.name AS supplierName,r.location_id AS locationId,r.reason,r.created_by_username AS createdBy,r.created_at AS createdAt,g.receipt_number AS receiptNumber FROM direct_supplier_returns r JOIN suppliers s ON s.id=r.supplier_id JOIN direct_goods_receipts g ON g.id=r.direct_goods_receipt_id WHERE r.id=?", id);
        if (rows.isEmpty()) throw new IllegalArgumentException("Supplier return was not found");
        Map<String,Object> result = new LinkedHashMap<>(rows.get(0));
        result.put("items", db.queryForList("SELECT i.id,i.variant_id AS variantId,p.name AS productName,v.variant_name AS variantName,v.sku,i.quantity,i.unit_cost AS unitCost FROM direct_supplier_return_items i JOIN product_variants v ON v.id=i.variant_id JOIN products p ON p.id=v.product_id WHERE i.return_id=? ORDER BY i.id", id));
        return result;
    }

    private Map<String,Object> replayReturn(Map<String,Object> prior, String fingerprint, String actorUsername) {
        Object stored = prior.get("requestFingerprint");
        if (!actorUsername.equals(String.valueOf(prior.get("createdByUsername")))
                || stored == null || !fingerprint.equalsIgnoreCase(String.valueOf(stored))) {
            throw new IllegalArgumentException("Supplier return idempotency key was already used with different or unverifiable details");
        }
        return detail(((Number) prior.get("id")).longValue());
    }

    private String returnFingerprint(long receiptId, String reason, List<?> items) {
        List<String> lines = new ArrayList<>();
        for (Object raw : items) {
            if (!(raw instanceof Map<?,?> item)) throw new IllegalArgumentException("Invalid supplier return line");
            long variantId = positive(item.get("variantId"), "variantId");
            int quantity = quantity(item.get("quantity"));
            lines.add(variantId + "|" + quantity);
        }
        Collections.sort(lines);
        String canonical = receiptId + "|" + reason + "|" + String.join(";", lines);
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(canonical.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }

    private static long positive(Object value,String field) { try { long n=Long.parseLong(String.valueOf(value)); if(n>0)return n; } catch(Exception ignored){} throw new IllegalArgumentException(field+" must be positive"); }
    private static int quantity(Object value) { try { int n=Integer.parseInt(String.valueOf(value)); if(n>=0)return n; } catch(Exception ignored){} throw new IllegalArgumentException("Return quantity must be a non-negative integer"); }
    private static String required(Object value,String field,int max) { String s=String.valueOf(value==null?"":value).trim(); if(s.isEmpty()||s.length()>max)throw new IllegalArgumentException(field+" is required (max "+max+")"); return s; }
}