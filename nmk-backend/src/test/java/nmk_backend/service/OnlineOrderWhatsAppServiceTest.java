package nmk_backend.service;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class OnlineOrderWhatsAppServiceTest {

    @Test
    void acceptsOnlyHttpsTrackingUrls() {
        assertEquals("https://stcourier.com/track/ABC123",
                OnlineOrderWhatsAppService.validateTrackingUrlForController("https://stcourier.com/track/ABC123"));
    }

    @Test
    void rejectsInsecureTrackingUrls() {
        assertThrows(IllegalArgumentException.class,
                () -> OnlineOrderWhatsAppService.validateTrackingUrlForController("http://stcourier.com/track/ABC123"));
    }

    @Test
    void rejectsTrackingUrlsWithEmbeddedCredentials() {
        assertThrows(IllegalArgumentException.class,
                () -> OnlineOrderWhatsAppService.validateTrackingUrlForController("https://user:secret@stcourier.com/track/ABC123"));
    }

    @Test
    void rejectsTrackingUrlsWithFragments() {
        assertThrows(IllegalArgumentException.class,
                () -> OnlineOrderWhatsAppService.validateTrackingUrlForController("https://stcourier.com/track/ABC123#private"));
    }

    @Test
    void rejectsOversizedTrackingUrls() {
        String url = "https://stcourier.com/" + "x".repeat(2050);
        assertThrows(IllegalArgumentException.class,
                () -> OnlineOrderWhatsAppService.validateTrackingUrlForController(url));
    }
}
