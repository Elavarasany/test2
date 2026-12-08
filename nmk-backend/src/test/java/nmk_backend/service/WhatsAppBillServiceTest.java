package nmk_backend.service;

import org.junit.jupiter.api.Test;

import java.util.Base64;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WhatsAppBillServiceTest {

    // Valid 1x1 RGB PNG with correct PNG chunk lengths and CRC checksums.
    private static final String VALID_PNG =
            "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAIAAACQd1PeAAAADElEQVR4nGP4//8/AAX+Av4N70a4AAAAAElFTkSuQmCC";

    // Same 1x1 PNG signature/IHDR, but its IDAT CRC is corrupt and chunk layout is truncated.
    private static final String CORRUPT_PNG =
            "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAIAAACQd1PeAAAADUlEQVR4nGP4z8AAAAMBAQDJ/pLvAAAAAElFTkSuQmCC";

    @Test
    void acceptsFullyDecodablePng() {
        assertTrue(WhatsAppBillService.isPng(Base64.getDecoder().decode(VALID_PNG)));
    }

    @Test
    void rejectsPngWithCorruptChunkChecksum() {
        assertFalse(WhatsAppBillService.isPng(Base64.getDecoder().decode(CORRUPT_PNG)));
    }

    @Test
    void rejectsBytesThatOnlyHavePngSignature() {
        byte[] truncated = Base64.getDecoder().decode(VALID_PNG);
        byte[] signatureOnly = java.util.Arrays.copyOf(truncated, 8);

        assertFalse(WhatsAppBillService.isPng(signatureOnly));
    }
}
