
package nmk_backend.service;

import nmk_backend.entity.Order;
import nmk_backend.exception.PaymentConfirmationConflictException;
import nmk_backend.repository.OrderRepository;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
@ActiveProfiles("mysql-test")
class OrderMySqlConcurrencyTest {

    @Autowired
    private PaymentVerificationService paymentService;

    @Autowired
    private OrderRepository orderRepository;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Test
    void concurrentSamePaymentIdIsConfirmedOnlyOnce() throws Exception {
        String razorpayOrderId = "ORDER-" + UUID.randomUUID();
        createPendingOrder(razorpayOrderId);

        List<Boolean> results = runConcurrently(
                () -> paymentService.confirmPayment(
                        razorpayOrderId, "pay_same"
                ).newlyConfirmed(),
                () -> paymentService.confirmPayment(
                        razorpayOrderId, "pay_same"
                ).newlyConfirmed()
        );

        assertEquals(1, results.stream().filter(Boolean::booleanValue).count());
        assertEquals(1, results.stream().filter(result -> !result).count());

        Order saved = orderRepository
                .findByRazorpayOrderId(razorpayOrderId)
                .orElseThrow();

        assertEquals("PAID", saved.getPaymentStatus());
        assertEquals("pay_same", saved.getRazorpayPaymentId());
        assertEquals("CONFIRMED", saved.getOrderStatus());
        assertFalse(saved.isStockReserved());
        assertNotNull(saved.getTrackingToken());
    }

    @Test
    void concurrentDifferentPaymentIdsCannotBothBeRecorded()
            throws Exception {

        String razorpayOrderId = "ORDER-" + UUID.randomUUID();
        createPendingOrder(razorpayOrderId);

        List<Boolean> results = runConcurrently(
                () -> confirmOrConflict(razorpayOrderId, "pay_first"),
                () -> confirmOrConflict(razorpayOrderId, "pay_second")
        );

        assertEquals(1, results.stream().filter(Boolean::booleanValue).count());
        assertEquals(1, results.stream().filter(result -> !result).count());

        Order saved = orderRepository
                .findByRazorpayOrderId(razorpayOrderId)
                .orElseThrow();

        assertEquals("PAID", saved.getPaymentStatus());
        assertTrue(
                "pay_first".equals(saved.getRazorpayPaymentId())
                        || "pay_second".equals(saved.getRazorpayPaymentId())
        );
        assertFalse(saved.isStockReserved());
    }

    @Test
    void checkoutIdempotencyKeyIsPersistedAndUniqueInMySql() {
        String key = "checkout-" + UUID.randomUUID();
        String fingerprint = "a".repeat(64);

        Order first = new Order();
        first.setTotalAmount(new BigDecimal("125.00"));
        first.setPaymentStatus("PENDING");
        first.setOrderStatus("PENDING");
        first.setCheckoutIdempotencyKey(key);
        first.setCheckoutRequestFingerprint(fingerprint);
        orderRepository.saveAndFlush(first);

        Order saved = orderRepository.findByCheckoutIdempotencyKey(key).orElseThrow();
        assertEquals(fingerprint, saved.getCheckoutRequestFingerprint());

        Order duplicate = new Order();
        duplicate.setTotalAmount(new BigDecimal("125.00"));
        duplicate.setPaymentStatus("PENDING");
        duplicate.setOrderStatus("PENDING");
        duplicate.setCheckoutIdempotencyKey(key);
        duplicate.setCheckoutRequestFingerprint(fingerprint);

        assertThrows(DataIntegrityViolationException.class,
                () -> orderRepository.saveAndFlush(duplicate));
    }

    @Test
    void orderHistoryFiltersSearchStatusAndInclusiveDateRangeInDatabase() {
        String unique = "OrderFilter-" + UUID.randomUUID();
        Order inRange = new Order();
        inRange.setCustomerName(unique);
        inRange.setPhone("+91 98765-43210");
        inRange.setTotalAmount(new BigDecimal("100.00"));
        inRange.setPaymentStatus("PAID");
        inRange.setOrderStatus("CONFIRMED");
        org.springframework.test.util.ReflectionTestUtils.setField(
                inRange, "orderDate", java.time.LocalDateTime.of(2026, 12, 4, 10, 30));
        orderRepository.saveAndFlush(inRange);

        Order outsideRange = new Order();
        outsideRange.setCustomerName(unique);
        outsideRange.setPhone("+91 98765-43210");
        outsideRange.setTotalAmount(new BigDecimal("200.00"));
        outsideRange.setPaymentStatus("PAID");
        outsideRange.setOrderStatus("DELIVERED");
        org.springframework.test.util.ReflectionTestUtils.setField(
                outsideRange, "orderDate", java.time.LocalDateTime.of(2026, 12, 5, 0, 0));
        orderRepository.saveAndFlush(outsideRange);

        var byNameAndStatus = orderRepository.findFilteredOrderIds(
                unique, null, "CONFIRMED",
                java.time.LocalDateTime.of(2026, 12, 4, 0, 0),
                java.time.LocalDateTime.of(2026, 12, 5, 0, 0),
                org.springframework.data.domain.PageRequest.of(0, 10)
        );
        assertEquals(List.of(inRange.getId()), byNameAndStatus.getContent());
        assertEquals(1, byNameAndStatus.getTotalElements());

        var byFormattedPhone = orderRepository.findFilteredOrderIds(
                "98765-43210", null, null, null, null,
                org.springframework.data.domain.PageRequest.of(0, 10)
        );
        assertTrue(byFormattedPhone.getContent().contains(inRange.getId()));
        assertTrue(byFormattedPhone.getContent().contains(outsideRange.getId()));
    }

    private boolean confirmOrConflict(
            String razorpayOrderId,
            String paymentId
    ) {
        try {
            return paymentService.confirmPayment(
                    razorpayOrderId, paymentId
            ).newlyConfirmed();
        } catch (PaymentConfirmationConflictException exception) {
            return false;
        }
    }

    private void createPendingOrder(String razorpayOrderId) {
        TransactionTemplate transaction =
                new TransactionTemplate(transactionManager);

        transaction.execute(status -> {
            Order order = new Order();
            order.setTotalAmount(new BigDecimal("125.00"));
            order.setPaymentStatus("CREATED");
            order.setOrderStatus("PENDING");
            order.setStockReserved(true);
            order.setRazorpayOrderId(razorpayOrderId);

            orderRepository.saveAndFlush(order);
            return null;
        });
    }

    private List<Boolean> runConcurrently(
            Callable<Boolean> first,
            Callable<Boolean> second
    ) throws Exception {

        ExecutorService executor = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);

        try {
            Future<Boolean> firstResult = executor.submit(() -> {
                ready.countDown();
                if (!start.await(15, TimeUnit.SECONDS)) {
                    throw new TimeoutException("Start signal timed out");
                }
                return first.call();
            });

            Future<Boolean> secondResult = executor.submit(() -> {
                ready.countDown();
                if (!start.await(15, TimeUnit.SECONDS)) {
                    throw new TimeoutException("Start signal timed out");
                }
                return second.call();
            });

            assertTrue(ready.await(15, TimeUnit.SECONDS));
            start.countDown();

            return List.of(
                    firstResult.get(30, TimeUnit.SECONDS),
                    secondResult.get(30, TimeUnit.SECONDS)
            );

        } finally {
            start.countDown();
            executor.shutdownNow();
        }
    }
}
