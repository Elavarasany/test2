package nmk_backend.service;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.web.server.ResponseStatusException;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class PrescriptionImageKitServiceTest {
    private static final String PRIVATE_KEY = "private_test";

    @Test
    void rejectsUnsupportedFileContentEvenWhenExtensionLooksValid() {
        PrescriptionImageKitService service =
                new PrescriptionImageKitService("https://ik.imagekit.io/test", PRIVATE_KEY);
        MockMultipartFile file = new MockMultipartFile(
                "file", "prescription.jpg", "image/jpeg", "not-an-image".getBytes()
        );
        ResponseStatusException error = assertThrows(ResponseStatusException.class, () -> service.upload(file));
        assertEquals(400, error.getStatusCode().value());
    }

    @Test
    void rejectsFilesOverFiveMegabytesBeforeCallingImageKit() {
        PrescriptionImageKitService service =
                new PrescriptionImageKitService("https://ik.imagekit.io/test", PRIVATE_KEY);
        MockMultipartFile file = new MockMultipartFile(
                "file", "large.pdf", "application/pdf", new byte[(5 * 1024 * 1024) + 1]
        );
        ResponseStatusException error = assertThrows(ResponseStatusException.class, () -> service.upload(file));
        assertEquals(400, error.getStatusCode().value());
    }

    @Test
    void acceptsAuthenticImageKitAssetProofAndRejectsTamperedMetadata() throws Exception {
        PrescriptionImageKitService service =
                new PrescriptionImageKitService("https://ik.imagekit.io/test", PRIVATE_KEY);
        String fileId = "imagekit_file_123456";
        String filePath = "/nmk-prescriptions/rx_0123456789abcdef0123456789abcdef.pdf";
        String format = "pdf";
        String payload = fileId + "|" + filePath + "|" + format;
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(PRIVATE_KEY.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        String proof = HexFormat.of().formatHex(mac.doFinal(payload.getBytes(StandardCharsets.UTF_8)));

        Map<String, Object> asset = Map.of(
                "fileId", fileId,
                "filePath", filePath,
                "format", format,
                "assetProof", proof
        );

        assertTrue(service.verifyUploadedAsset(asset));

        Map<String, Object> tampered = Map.of(
                "fileId", fileId,
                "filePath", "/nmk-prescriptions/rx_ffffffffffffffffffffffffffffffff.pdf",
                "format", format,
                "assetProof", proof
        );
        assertFalse(service.verifyUploadedAsset(tampered));
    }

    @Test
    void rejectsUntrustedOrMalformedAssetMetadata() {
        PrescriptionImageKitService service =
                new PrescriptionImageKitService("https://ik.imagekit.io/test", PRIVATE_KEY);
        assertFalse(service.verifyUploadedAsset(Map.of(
                "fileId", "untrusted-file",
                "filePath", "/other-folder/private-file.pdf",
                "format", "pdf",
                "assetProof", "a".repeat(64)
        )));
    }

    @Test
    void rejectsPrivateUploadWhenCredentialsAreMissing() {
        PrescriptionImageKitService service = new PrescriptionImageKitService("", "", "");
        MockMultipartFile file = new MockMultipartFile(
                "file", "prescription.pdf", "application/pdf", "%PDF-1.7".getBytes()
        );
        ResponseStatusException error = assertThrows(ResponseStatusException.class, () -> service.upload(file));
        assertEquals(503, error.getStatusCode().value());
    }
}