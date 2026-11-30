package nmk_backend.service;

import nmk_backend.repository.OrderRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;

@Component
public class ExpiredOrderReservationScheduler {

    private static final Logger log = LoggerFactory.getLogger(ExpiredOrderReservationScheduler.class);

    private final OrderRepository orderRepository;
    private final OrderService orderService;
    private final int batchSize;

    public ExpiredOrderReservationScheduler(
            OrderRepository orderRepository,
            OrderService orderService,
            @Value("${orders.reservation-expiry.batch-size:100}") int batchSize
    ) {
        this.orderRepository = orderRepository;
        this.orderService = orderService;
        this.batchSize = Math.max(1, Math.min(batchSize, 500));
    }

    @Scheduled(fixedDelayString = "${orders.reservation-expiry.fixed-delay-ms:60000}")
    public void releaseExpiredUnstartedReservations() {
        Page<Long> expired = orderRepository.findExpiredUnstartedReservationIds(
                LocalDateTime.now(),
                PageRequest.of(0, batchSize, Sort.by(Sort.Direction.ASC, "id"))
        );

        int released = 0;
        for (Long orderId : expired.getContent()) {
            try {
                // cancelPendingOrder re-locks and rechecks the order state before releasing stock.
                orderService.cancelPendingOrder(orderId);
                released++;
            } catch (RuntimeException failure) {
                // Leave failed or concurrently changed orders for the next scheduled pass.
                log.warn("Expired checkout reservation was not released; orderId={}, exceptionType={}",
                        orderId, failure.getClass().getSimpleName());
            }
        }

        if (released > 0) {
            log.info("Released {} expired checkout reservation(s) that never started payment creation", released);
        }
    }
}
