package nmk_backend.service;

import io.imagekit.client.ImageKitClient;
import io.imagekit.client.okhttp.ImageKitOkHttpClient;
import io.imagekit.models.SrcOptions;
import io.imagekit.models.files.FileUploadParams;
import io.imagekit.models.files.FileUploadResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Service
public class PrescriptionImageKitService {
    public static final long MAX_FILE_BYTES = 5L * 1024 * 1024;
    private static final Set<String> ALLOWED_FORMATS = Set.of("jpg", "jpeg", "png", "webp", "pdf");

    private final String urlEndpoint;
    private final String publicKey;
    private final String privateKey;
    private final ImageKitClient imageKit;

    public PrescriptionImageKitService(
            @Value("${imagekit.url-endpoint:}") String urlEndpoint,
            @Value("${imagekit.public-key:}") String publicKey,
            @Value("${imagekit.private-key:}") String privateKey
    ) {
        this.urlEndpoint = urlEndpoint == null ? "" : urlEndpoint.trim().replaceAll("/+$", "");
        this.publicKey = publicKey == null ? "" : publicKey.trim();
        this.privateKey = privateKey == null ? "" : privateKey.trim();
        this.imageKit = this.privateKey.isBlank()
                ? null
                : ImageKitOkHttpClient.builder().privateKey(this.privateKey).build();
    }

    public Map<String, Object> upload(MultipartFile file) {
        requireConfigured();
        if (file == null || file.isEmpty() || file.getSize() > MAX_FILE_BYTES) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose a prescription file smaller than 5 MB.");
        }
        try {
            byte[] bytes = file.getBytes();
            if (bytes.length == 0 || bytes.length > MAX_FILE_BYTES) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose a prescription file smaller than 5 MB.");
            }
            String format = detectFormat(bytes);
            String fileName = "rx_" + UUID.randomUUID().toString().replace("-", "") + "." + format;
            FileUploadResponse uploaded = imageKit.files().upload(FileUploadParams.builder()
                    .file(bytes)
                    .fileName(fileName)
                    .folder("/nmk-prescriptions")
                    .isPrivateFile(true)
                    .useUniqueFileName(false)
                    .overwriteFile(false)
                    .build());

            String fileId = uploaded.fileId().orElse("");
            String filePath = uploaded.filePath().orElse("");
            boolean privateFile = uploaded.isPrivateFile().orElse(false);
            String returnedType = uploaded.fileType().orElse("");
            if (fileId.isBlank()
                    || !filePath.matches("/nmk-prescriptions/rx_[a-f0-9]{32}\\.(jpg|jpeg|png|webp|pdf)")
                    || !privateFile
                    || !("pdf".equals(format) ? "non-image".equals(returnedType) : "image".equals(returnedType))) {
                throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "ImageKit returned an invalid private asset.");
            }

            return Map.of(
                    "fileId", fileId,
                    "filePath", filePath,
                    "format", format,
                    "assetProof", createAssetProof(fileId, filePath, format),
                    "imageName", safeFileName(file.getOriginalFilename())
            );
        } catch (ResponseStatusException exception) {
            throw exception;
        } catch (Exception exception) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Prescription storage is temporarily unavailable.");
        }
    }

    public boolean verifyUploadedAsset(Map<String, Object> asset) {
        if (!isValidAssetShape(asset) || privateKey.isBlank()) return false;
        try {
            String expectedProof = createAssetProof(
                    String.valueOf(asset.get("fileId")),
                    String.valueOf(asset.get("filePath")),
                    String.valueOf(asset.get("format")).toLowerCase(Locale.ROOT));
            byte[] expected = expectedProof.getBytes(StandardCharsets.US_ASCII);
            byte[] actual = String.valueOf(asset.get("assetProof")).getBytes(StandardCharsets.US_ASCII);
            return MessageDigest.isEqual(expected, actual);
        } catch (RuntimeException exception) {
            return false;
        }
    }

    public String createPrivateDownloadUrl(Map<String, Object> asset) {
        requireConfigured();
        if (!verifyUploadedAsset(asset)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Prescription asset details are invalid.");
        }
        try {
            return imageKit.helper().buildUrl(SrcOptions.builder()
                    .urlEndpoint(urlEndpoint)
                    .src(String.valueOf(asset.get("filePath")))
                    .signed(true)
                    .expiresIn(300.0)
                    .build());
        } catch (Exception exception) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Unable to create a secure prescription link.");
        }
    }

    private boolean isValidAssetShape(Map<String, Object> asset) {
        if (asset == null) return false;
        String id = String.valueOf(asset.getOrDefault("fileId", ""));
        String path = String.valueOf(asset.getOrDefault("filePath", ""));
        String format = String.valueOf(asset.getOrDefault("format", "")).toLowerCase(Locale.ROOT);
        String proof = String.valueOf(asset.getOrDefault("assetProof", ""));
        return id.matches("[A-Za-z0-9_-]{8,128}")
                && path.matches("/nmk-prescriptions/rx_[a-f0-9]{32}\\.(jpg|jpeg|png|webp|pdf)")
                && ALLOWED_FORMATS.contains(format)
                && proof.matches("[a-fA-F0-9]{64}");
    }

    private String createAssetProof(String fileId, String filePath, String format) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(privateKey.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            String payload = fileId + "|" + filePath + "|" + format.toLowerCase(Locale.ROOT);
            return HexFormat.of().formatHex(mac.doFinal(payload.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception exception) {
            throw new IllegalStateException("Unable to verify private prescription metadata.", exception);
        }
    }

    private void requireConfigured() {
        if (urlEndpoint.isBlank() || publicKey.isBlank() || privateKey.isBlank() || imageKit == null) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "Secure prescription storage is not configured.");
        }
    }

    private String detectFormat(byte[] bytes) {
        if (bytes.length >= 3 && (bytes[0] & 0xff) == 0xff && (bytes[1] & 0xff) == 0xd8 && (bytes[2] & 0xff) == 0xff) return "jpg";
        if (bytes.length >= 8 && (bytes[0] & 0xff) == 0x89
                && bytes[1] == 'P' && bytes[2] == 'N' && bytes[3] == 'G'
                && bytes[4] == 13 && bytes[5] == 10 && bytes[6] == 26 && bytes[7] == 10) return "png";
        if (bytes.length >= 12 && bytes[0] == 'R' && bytes[1] == 'I' && bytes[2] == 'F' && bytes[3] == 'F'
                && bytes[8] == 'W' && bytes[9] == 'E' && bytes[10] == 'B' && bytes[11] == 'P') return "webp";
        if (bytes.length >= 5 && bytes[0] == '%' && bytes[1] == 'P' && bytes[2] == 'D' && bytes[3] == 'F' && bytes[4] == '-') return "pdf";
        throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "The selected file is not a supported JPG, PNG, WEBP or PDF.");
    }

    public String safeFileName(String value) {
        if (value == null) return "prescription";
        String clean = value.replaceAll("[\\\\/\\r\\n\\p{Cntrl}]", "_").trim();
        if (clean.isBlank()) return "prescription";
        return clean.length() > 255 ? clean.substring(0, 255) : clean;
    }
}