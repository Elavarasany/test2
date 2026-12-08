package nmk_backend.security;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

import static org.junit.jupiter.api.Assertions.assertEquals;

class TrustedProxyClientAddressResolverTest {

    @Test
    void ignoresForwardingHeaderWhenSocketPeerIsNotTrusted() {
        var resolver = new TrustedProxyClientAddressResolver("10.0.0.0/8");
        var request = request("198.51.100.8", "203.0.113.9");

        assertEquals("198.51.100.8", resolver.resolve(request));
    }

    @Test
    void usesClientAddressOnlyWhenSocketPeerIsTrusted() {
        var resolver = new TrustedProxyClientAddressResolver("10.0.0.0/8");
        var request = request("10.1.2.3", "198.51.100.24");

        assertEquals("198.51.100.24", resolver.resolve(request));
    }

    @Test
    void walksForwardedChainFromNearestProxyTowardClient() {
        var resolver = new TrustedProxyClientAddressResolver("10.0.0.0/8, 192.0.2.0/24");
        var request = request("10.1.2.3", "203.0.113.77, 192.0.2.14");

        assertEquals("203.0.113.77", resolver.resolve(request));
    }

    @Test
    void malformedForwardingHeaderFallsBackToSocketPeer() {
        var resolver = new TrustedProxyClientAddressResolver("10.0.0.0/8");
        var request = request("10.1.2.3", "198.51.100.24, not-an-ip");

        assertEquals("10.1.2.3", resolver.resolve(request));
    }

    @Test
    void emptyTrustListNeverUsesForwardingHeader() {
        var resolver = new TrustedProxyClientAddressResolver("");
        var request = request("10.1.2.3", "198.51.100.24");

        assertEquals("10.1.2.3", resolver.resolve(request));
    }

    private static MockHttpServletRequest request(String peer, String forwardedFor) {
        var request = new MockHttpServletRequest();
        request.setRemoteAddr(peer);
        request.addHeader("X-Forwarded-For", forwardedFor);
        return request;
    }
}
