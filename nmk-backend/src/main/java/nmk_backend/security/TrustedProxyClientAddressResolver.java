package nmk_backend.security;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.security.web.util.matcher.IpAddressMatcher;

import java.util.Arrays;
import java.util.List;

/**
 * Resolves a client address without trusting forwarding headers from arbitrary peers.
 * Configure only the actual reverse-proxy CIDRs in app.rate-limit.trusted-proxies.
 */
public final class TrustedProxyClientAddressResolver {
    private final List<IpAddressMatcher> trustedProxies;

    public TrustedProxyClientAddressResolver(String trustedProxyCidrs) {
        this.trustedProxies = trustedProxyCidrs == null || trustedProxyCidrs.isBlank()
                ? List.of()
                : Arrays.stream(trustedProxyCidrs.split(","))
                    .map(String::trim)
                    .filter(value -> !value.isEmpty())
                    .map(IpAddressMatcher::new)
                    .toList();
    }

    public String resolve(HttpServletRequest request) {
        String peerAddress = request.getRemoteAddr();
        if (peerAddress == null || peerAddress.isBlank() || !isTrusted(peerAddress)) {
            return safe(peerAddress);
        }

        String forwardedFor = request.getHeader("X-Forwarded-For");
        if (forwardedFor == null || forwardedFor.isBlank()) {
            return safe(peerAddress);
        }

        List<String> chain = Arrays.stream(forwardedFor.split(",", -1))
                .map(String::trim)
                .toList();
        if (chain.isEmpty() || chain.stream().anyMatch(value -> !isIpLiteral(value))) {
            // Fail closed to the proxy address if the header is malformed.
            return safe(peerAddress);
        }

        // Walk from the socket peer toward the client, ignoring trusted proxy hops.
        for (int i = chain.size() - 1; i >= 0; i--) {
            String candidate = chain.get(i);
            if (!isTrusted(candidate)) {
                return candidate;
            }
        }
        return safe(peerAddress);
    }

    private boolean isTrusted(String address) {
        return trustedProxies.stream().anyMatch(matcher -> matcher.matches(address));
    }

    private static boolean isIpLiteral(String value) {
        if (value == null || value.isBlank() || value.indexOf('%') >= 0) {
            return false;
        }
        try {
            return new IpAddressMatcher(value).matches(value);
        } catch (IllegalArgumentException invalidAddress) {
            return false;
        }
    }

    private static String safe(String value) {
        return value == null || value.isBlank() ? "unknown" : value;
    }
}
