package nmk_backend.dto;

import org.junit.jupiter.api.Test;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;

class PrescriptionResponseSanitizerTest {
    @Test
    void imagePrescriptionExposesOnlyDisplayNameAndMode() {
        Map<String, Object> safe = PrescriptionResponseSanitizer.fromJson("""
                {"mode":"image","imageName":"rx.pdf","publicId":"secret-id",
                 "signature":"secret-signature","assetProof":"proof","version":4,
                 "resourceType":"raw","format":"pdf","imageUrl":"https://private.invalid"}
                """);
        assertEquals(Map.of("mode", "image", "imageName", "rx.pdf"), safe);
    }

    @Test
    void manualAndContactPrescriptionsKeepOnlyFieldsUsedByTheUi() {
        Map<String, Object> safe = PrescriptionResponseSanitizer.fromJson("""
                {"mode":"contact","right":{"sph":"-1.00","cyl":"","axis":"","boxes":2,
                 "publicId":"secret"},"left":{"sph":"-0.50","baseCurve":"secret"},
                 "assetProof":"secret"}
                """);
        assertEquals("contact", safe.get("mode"));
        assertEquals(Map.of("sph", "-1.00", "cyl", "", "axis", "", "boxes", 2), safe.get("right"));
        assertEquals(Map.of("sph", "-0.50"), safe.get("left"));
        assertFalse(safe.containsKey("assetProof"));
    }

    @Test
    void malformedOrUnrecognizedPrescriptionDoesNotLeakRawData() {
        assertNull(PrescriptionResponseSanitizer.fromJson("{not-json"));
        assertNull(PrescriptionResponseSanitizer.fromJson("{\"publicId\":\"secret\"}"));
    }
}
