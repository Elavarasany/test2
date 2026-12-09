package nmk_backend.monitoring;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Adds a safe correlation ID to every HTTP response and emits operational
 * signals for server failures and slow requests. Query strings and request
 * bodies are deliberately excluded from logs to avoid leaking customer data.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class RequestObservabilityFilter extends OncePerRequestFilter {
    private static final Logger log = LoggerFactory.getLogger(RequestObservabilityFilter.class);
    private static final Pattern SAFE_REQUEST_ID = Pattern.compile("[A-Za-z0-9._-]{1,64}");
    private static final long SLOW_REQUEST_MILLIS = 3000L;
    private static final String REQUEST_ID_HEADER = "X-Request-Id";

    private final OperationalAlertService alertService;

    public RequestObservabilityFilter(OperationalAlertService alertService) {
        this.alertService = alertService;
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain
    ) throws ServletException, IOException {
        String suppliedId = request.getHeader(REQUEST_ID_HEADER);
        String requestId = suppliedId != null && SAFE_REQUEST_ID.matcher(suppliedId).matches()
                ? suppliedId
                : UUID.randomUUID().toString();
        long startedAt = System.nanoTime();
        MDC.put("requestId", requestId);
        response.setHeader(REQUEST_ID_HEADER, requestId);

        try {
            filterChain.doFilter(request, response);
        } catch (IOException | ServletException | RuntimeException exception) {
            log.error("http_request_exception requestId={} method={} path={}",
                    requestId, request.getMethod(), request.getRequestURI(), exception);
            alertService.sendAlert("http_request_exception", "critical", requestId,
                    request.getMethod(), request.getRequestURI(), 500, (System.nanoTime() - startedAt) / 1_000_000L);
            throw exception;
        } finally {
            long durationMillis = (System.nanoTime() - startedAt) / 1_000_000L;
            int status = response.getStatus();
            if (status >= 500) {
                log.error("http_server_error requestId={} method={} path={} status={} durationMs={}",
                        requestId, request.getMethod(), request.getRequestURI(), status, durationMillis);
                alertService.sendAlert("http_server_error", "critical", requestId,
                        request.getMethod(), request.getRequestURI(), status, durationMillis);
            } else if (durationMillis >= SLOW_REQUEST_MILLIS) {
                log.warn("http_slow_request requestId={} method={} path={} status={} durationMs={}",
                        requestId, request.getMethod(), request.getRequestURI(), status, durationMillis);
                alertService.sendAlert("http_slow_request", "warning", requestId,
                        request.getMethod(), request.getRequestURI(), status, durationMillis);
            }
            MDC.remove("requestId");
        }
    }
}
