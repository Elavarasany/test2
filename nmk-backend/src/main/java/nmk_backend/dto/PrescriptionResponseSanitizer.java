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
        if ("image".equals(mode)) {
            Object imageName = raw.get("imageName");
            if (imageName instanceof String name && !name.isBlank()) {
                safe.put("imageName", name.length() > 255 ? name.substring(0, 255) : name);
            }
            return safe;
        }
        if ("manual".equals(mode) || "contact".equals(mode)) {
            safe.put("right", sanitizeEye(raw.get("right")));
            safe.put("left", sanitizeEye(raw.get("left")));
        }
        return safe;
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
