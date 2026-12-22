package nmk_backend.dto;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/** Whitelists prescription fields required by the admin/POS UI. */
public final class PrescriptionResponseSanitizer {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Set<String> EYE_FIELDS = Set.of("sph", "cyl", "axis", "add", "boxes");

    private PrescriptionResponseSanitizer() {}

    public static Map<String, Object> fromJson(String json) {
        if (json == null || json.isBlank()) return null;
        try {
            Map<String, Object> raw = JSON.readValue(json, new TypeReference<Map<String, Object>>() {});
            return sanitize(raw);
        } catch (Exception ignored) {
            return null;
        }
    }

    public static Map<String, Object> sanitize(Map<String, Object> raw) {
        if (raw == null) return null;
        Object rawMode = raw.get("mode");
        String mode = rawMode == null ? "" : String.valueOf(rawMode).trim().toLowerCase();
        if (mode.isBlank() && (raw.containsKey("right") || raw.containsKey("left"))) mode = "manual";
        if (mode.isBlank()) return null;

        Map<String, Object> safe = new LinkedHashMap<>();
        safe.put("mode", mode);
        Object rawCoatings = raw.get("coatings");
        if (rawCoatings instanceof java.util.List<?> list) {
            java.util.List<Map<String, Object>> coatings = new java.util.ArrayList<>();
            for (Object entry : list) {
                if (!(entry instanceof Map<?, ?> row)) continue;
                Object type = row.get("type"), brand = row.get("brand"), price = row.get("price");
                if (type instanceof String t && brand instanceof String b && price instanceof Number) {
                    Map<String, Object> coating = new LinkedHashMap<>();
                    coating.put("type", t.length() > 100 ? t.substring(0, 100) : t);
                    coating.put("brand", b.length() > 100 ? b.substring(0, 100) : b);
                    Object rawMaterial = row.get("material");
                    if (rawMaterial instanceof String material && !material.isBlank()) {
                        coating.put("material", material.length() > 100
                                ? material.substring(0, 100) : material.trim());
                    }
                    Object rawIndex = row.get("index");
                    if (rawIndex instanceof String index && !index.isBlank()) {
                        coating.put("index", index.length() > 30
                                ? index.substring(0, 30) : index.trim());
                    }
                    coating.put("price", price);
                    coatings.add(coating);
                }
            }
            safe.put("coatings", coatings);
        }
        if ("none".equals(mode)) return safe;
        if ("image".equals(mode)) {
            Object imageName = raw.get("imageName");
            if (imageName instanceof String name && !name.isBlank()) {
                safe.put("imageName", name.length() > 255 ? name.substring(0, 255) : name);
            }
            copyReadingSet(raw, safe, "oldPower");
            copyReadingSet(raw, safe, "arPower");
            return safe;
        }
        if ("manual".equals(mode) || "contact".equals(mode)) {
            safe.put("right", sanitizeEye(raw.get("right")));
            safe.put("left", sanitizeEye(raw.get("left")));
            if ("manual".equals(mode)) {
                copyReadingSet(raw, safe, "oldPower");
                copyReadingSet(raw, safe, "arPower");
            }
        }
        return safe;
    }

    private static void copyReadingSet(Map<String, Object> raw, Map<String, Object> target, String key) {
        Map<String, Object> reading = sanitizeReadingSet(raw.get(key));
        if (reading != null) target.put(key, reading);
    }

    private static Map<String, Object> sanitizeReadingSet(Object value) {
        if (!(value instanceof Map<?, ?> raw)) return null;
        Map<String, Object> safe = new LinkedHashMap<>();
        if (raw.get("sameForBothEyes") instanceof Boolean same) safe.put("sameForBothEyes", same);
        if (raw.get("hasCylinder") instanceof Boolean cylinder) safe.put("hasCylinder", cylinder);
        Map<String, Object> right = sanitizeEye(raw.get("right"));
        Map<String, Object> left = sanitizeEye(raw.get("left"));
        if (right != null && !right.isEmpty()) safe.put("right", right);
        if (left != null && !left.isEmpty()) safe.put("left", left);
        return safe.isEmpty() ? null : safe;
    }

    private static Map<String, Object> sanitizeEye(Object value) {
        if (!(value instanceof Map<?, ?> eye)) return null;
        Map<String, Object> safe = new LinkedHashMap<>();
        for (String field : EYE_FIELDS) {
            if (eye.containsKey(field)) safe.put(field, eye.get(field));
        }
        return safe;
    }
}
