package nmk_backend.service;

import nmk_backend.dto.RazorpayOrderSnapshot;
import nmk_backend.dto.RazorpayPaymentAttemptSnapshot;
import nmk_backend.entity.Order;
import nmk_backend.repository.OrderRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.List;

@Component
public class ExpiredOrderReservationScheduler {

    private static final Logger log = LoggerFactory.getLogger(ExpiredOrderReservationScheduler.class);
    private static final List<String> DEFINITELY_UNPAID_PAYMENT_STATES = List.of("failed", "error");

    private final OrderRepository orderRepository;
    private final OrderService orderService;
    private final RazorpayOrderStatusGateway providerGateway;
    private final int batchSize;

    public ExpiredOrderReservationScheduler(
            OrderRepository orderRepository,
            OrderService orderService,
            RazorpayOrderStatusGateway providerGateway,
            @Value("${orders.reservation-expiry.batch-size:100}") int batchSize
    ) {
        this.orderRepository = orderRepository;
        this.orderService = orderService;
        this.providerGateway = providerGateway;
        this.batchSize = Math.max(1, Math.min(batchSize, 500));
    }

    @Scheduled(fixedDelayString = "${orders.reservation-expiry.fixed-delay-ms:60000}")
    public void releaseExpiredUnstartedReservations() {
        Page<Long> expired = orderRepository.findExpiredUnstartedReservationIds(
                LocalDateTime.now(), PageRequest.of(0, batchSize));

        int released = 0;
        for (Long orderId : expired.getContent()) {
            try {
                orderService.cancelPendingOrder(orderId);
                released++;
            } catch (RuntimeException failure) {
                log.warn("Expired unstarted reservation was not released; orderId={}, exceptionType={}",
                        orderId, failure.getClass().getSimpleName());
            }
        }
        if (released > 0) {
            log.info("Released {} expired checkout reservation(s) before payment creation", released);
        }

        releaseExpiredInProgressReservations();
        releaseExpiredCreatedReservations();
    }

    /**
     * An IN_PROGRESS checkout has not returned a Razorpay order ID to the
     * browser. If the reservation expires first, the row lock ensures either
     * this worker cancels it or the checkout request records its provider ID
     * before expiry. A late provider response is then rejected by
     * OrderService.markRazorpayOrderCreated and is never exposed to the client.
     */
    private void releaseExpiredInProgressReservations() {
        Page<Long> expired = orderRepository.findExpiredInProgressReservationIds(
                LocalDateTime.now(), PageRequest.of(0, batchSize));

        int released = 0;
        for (Long orderId : expired.getContent()) {
            try {
                orderService.cancelExpiredInProgressOrder(orderId);
                released++;
            } catch (RuntimeException failure) {
                log.warn("Expired in-progress checkout was not released; orderId={}, exceptionType={}",
                        orderId, failure.getClass().getSimpleName());
            }
        }
        if (released > 0) {
            log.info("Released {} expired checkout reservation(s) after payment creation did not complete", released);
        }
    }

    private void releaseExpiredCreatedReservations() {
        Page<Long> expired = orderRepository.findExpiredCreatedReservationIds(
                LocalDateTime.now(), PageRequest.of(0, batchSize));

        int released = 0;
        for (Long orderId : expired.getContent()) {
            try {
                Order localOrder = orderRepository.findById(orderId).orElse(null);
                if (localOrder == null || !hasDefinitiveUnpaidProviderResult(localOrder)) {
                    continue;
                }
                // Re-lock and re-check local order state before releasing inventory.
                orderService.cancelExpiredCreatedOrder(orderId);
                released++;
            } catch (RuntimeException failure) {
                log.warn("Expired Razorpay checkout was not released; orderId={}, exceptionType={}",
                        orderId, failure.getClass().getSimpleName());
            }
        }
        if (released > 0) {
            log.info("Released {} expired checkout reservation(s) after Razorpay confirmed no successful payment", released);
        }
    }

    private boolean hasDefinitiveUnpaidProviderResult(Order localOrder) {
        String providerOrderId = localOrder.getRazorpayOrderId();
        if (providerOrderId == null || providerOrderId.isBlank()) return false;

        try {
            RazorpayOrderSnapshot provider = providerGateway.fetchOrderAndPayments(providerOrderId);
            if (provider == null
                    || !providerOrderId.equals(provider.orderId())
                    || !"INR".equalsIgnoreCase(provider.currency())
                    || !amountMatches(localOrder.getTotalAmount(), provider.amountPaise())
                    || !List.of("created", "attempted").contains(
                            provider.status() == null ? "" : provider.status().toLowerCase(java.util.Locale.ROOT))
                    || (provider.amountPaidPaise() != null && provider.amountPaidPaise() != 0)) {
                return false;
            }

            List<RazorpayPaymentAttemptSnapshot> payments =
                    provider.payments() == null ? List.of() : provider.payments();

            // A non-zero attempt count with no returned attempts is inconsistent, not proof of failure.
            if (payments.isEmpty()) {
                return provider.attempts() == null || provider.attempts() == 0;
            }
            if (provider.attempts() != null && provider.attempts() != payments.size()) {
                return false;
            }

            // Any captured, authorized, pending, or unknown attempt is ambiguous: retain stock.
            return payments.stream().allMatch(payment ->
                    payment != null
                            && payment.status() != null
                            && DEFINITELY_UNPAID_PAYMENT_STATES.contains(
                                    payment.status().toLowerCase(java.util.Locale.ROOT))
                            && !Boolean.TRUE.equals(payment.captured()));
        } catch (Exception unavailable) {
            log.warn("Could not verify Razorpay status for expired checkout; orderId={}, exceptionType={}",
                    localOrder.getId(), unavailable.getClass().getSimpleName());
            return false;
        }
    }

    private boolean amountMatches(BigDecimal expectedAmount, Integer providerAmountPaise) {
        if (expectedAmount == null || providerAmountPaise == null) return false;
        try {
            return expectedAmount.multiply(BigDecimal.valueOf(100))
                    .setScale(0, RoundingMode.UNNECESSARY)
                    .intValueExact() == providerAmountPaise;
        } catch (ArithmeticException invalidAmount) {
            return false;
        }
    }
}
