package nmk_backend.service;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.web.server.ResponseStatusException;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class PrescriptionImageKitServiceTest {
    @Test
    void rejectsUnsupportedFileContentEvenWhenExtensionLooksValid() {
        PrescriptionImageKitService service =
                new PrescriptionImageKitService("https://ik.imagekit.io/test", "public_test", "private_test");
        MockMultipartFile file = new MockMultipartFile(
                "file", "prescription.jpg", "image/jpeg", "not-an-image".getBytes()
        );
        ResponseStatusException error = assertThrows(ResponseStatusException.class, () -> service.upload(file));
        assertEquals(400, error.getStatusCode().value());
    }

    @Test
    void rejectsFilesOverFiveMegabytesBeforeCallingImageKit() {
        PrescriptionImageKitService service =
                new PrescriptionImageKitService("https://ik.imagekit.io/test", "public_test", "private_test");
        MockMultipartFile file = new MockMultipartFile(
                "file", "large.pdf", "application/pdf", new byte[(5 * 1024 * 1024) + 1]
        );
        ResponseStatusException error = assertThrows(ResponseStatusException.class, () -> service.upload(file));
        assertEquals(400, error.getStatusCode().value());
    }

    @Test
    void rejectsUntrustedOrMalformedAssetMetadata() {
        PrescriptionImageKitService service =
                new PrescriptionImageKitService("https://ik.imagekit.io/test", "public_test", "private_test");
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
