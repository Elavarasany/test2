package nmk_backend.service;

import nmk_backend.dto.RazorpayOrderSnapshot;
import nmk_backend.dto.RazorpayPaymentAttemptSnapshot;
import nmk_backend.entity.Order;
import nmk_backend.repository.OrderRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class ExpiredOrderReservationSchedulerTest {

    @Mock private OrderRepository orderRepository;
    @Mock private OrderService orderService;
    @Mock private RazorpayOrderStatusGateway providerGateway;

    @BeforeEach
    void defaultInProgressQueryToEmptyPage() {
        when(orderRepository.findExpiredInProgressReservationIds(any(LocalDateTime.class), any(PageRequest.class)))
                .thenReturn(new PageImpl<>(List.of()));
    }

    private ExpiredOrderReservationScheduler scheduler() {
        return new ExpiredOrderReservationScheduler(orderRepository, orderService, providerGateway, 100);
    }

    @Test
    void cancelsOnlyIdsReturnedBySafeExpiredUnstartedQuery() {
        when(orderRepository.findExpiredUnstartedReservationIds(any(LocalDateTime.class), any(PageRequest.class)))
                .thenReturn(new PageImpl<>(List.of(11L, 12L)));
        when(orderRepository.findExpiredCreatedReservationIds(any(LocalDateTime.class), any(PageRequest.class)))
                .thenReturn(new PageImpl<>(List.of()));

        scheduler().releaseExpiredUnstartedReservations();

        verify(orderService).cancelPendingOrder(11L);
        verify(orderService).cancelPendingOrder(12L);
        verifyNoMoreInteractions(orderService);
    }

    @Test
    void continuesWhenOneUnstartedReservationCannotBeReleased() {
        when(orderRepository.findExpiredUnstartedReservationIds(any(LocalDateTime.class), any(PageRequest.class)))
                .thenReturn(new PageImpl<>(List.of(21L, 22L)));
        when(orderRepository.findExpiredCreatedReservationIds(any(LocalDateTime.class), any(PageRequest.class)))
                .thenReturn(new PageImpl<>(List.of()));
        doThrow(new IllegalStateException("State changed")).when(orderService).cancelPendingOrder(21L);

        scheduler().releaseExpiredUnstartedReservations();

        verify(orderService).cancelPendingOrder(21L);
        verify(orderService).cancelPendingOrder(22L);
    }

    @Test
    void releasesCreatedReservationOnlyWhenProviderConfirmsFailedAttempts() throws Exception {
        Order order = expiredOrder();
        when(orderRepository.findExpiredUnstartedReservationIds(any(LocalDateTime.class), any(PageRequest.class)))
                .thenReturn(new PageImpl<>(List.of()));
        when(orderRepository.findExpiredCreatedReservationIds(any(LocalDateTime.class), any(PageRequest.class)))
                .thenReturn(new PageImpl<>(List.of(31L)));
        when(orderRepository.findById(31L)).thenReturn(Optional.of(order));
        when(providerGateway.fetchOrderAndPayments("order_abc123")).thenReturn(
                new RazorpayOrderSnapshot("order_abc123", "attempted", 10000, 0, 10000,
                        "INR", 1, List.of(new RazorpayPaymentAttemptSnapshot("pay_1", "failed", 10000, "INR", false))));

        scheduler().releaseExpiredUnstartedReservations();

        verify(orderService).cancelExpiredCreatedOrder(31L);
    }

    @Test
    void keepsReservationWhenProviderShowsCapturedOrAmbiguousPayment() throws Exception {
        Order order = expiredOrder();
        when(orderRepository.findExpiredUnstartedReservationIds(any(LocalDateTime.class), any(PageRequest.class)))
                .thenReturn(new PageImpl<>(List.of()));
        when(orderRepository.findExpiredCreatedReservationIds(any(LocalDateTime.class), any(PageRequest.class)))
                .thenReturn(new PageImpl<>(List.of(32L)));
        when(orderRepository.findById(32L)).thenReturn(Optional.of(order));
        when(providerGateway.fetchOrderAndPayments("order_abc123")).thenReturn(
                new RazorpayOrderSnapshot("order_abc123", "attempted", 10000, 10000, 0,
                        "INR", 1, List.of(new RazorpayPaymentAttemptSnapshot("pay_2", "captured", 10000, "INR", true))));

        scheduler().releaseExpiredUnstartedReservations();

        verify(orderService, never()).cancelExpiredCreatedOrder(anyLong());
    }

    @Test
    void keepsReservationWhenProviderStatusCannotBeFetched() throws Exception {
        Order order = expiredOrder();
        when(orderRepository.findExpiredUnstartedReservationIds(any(LocalDateTime.class), any(PageRequest.class)))
                .thenReturn(new PageImpl<>(List.of()));
        when(orderRepository.findExpiredCreatedReservationIds(any(LocalDateTime.class), any(PageRequest.class)))
                .thenReturn(new PageImpl<>(List.of(33L)));
        when(orderRepository.findById(33L)).thenReturn(Optional.of(order));
        when(providerGateway.fetchOrderAndPayments("order_abc123")).thenThrow(new RuntimeException("offline"));

        scheduler().releaseExpiredUnstartedReservations();

        verify(orderService, never()).cancelExpiredCreatedOrder(anyLong());
    }

    @Test
    void clampsConfiguredBatchSize() {
        when(orderRepository.findExpiredUnstartedReservationIds(any(LocalDateTime.class), any(PageRequest.class)))
                .thenReturn(new PageImpl<>(List.of()));
        when(orderRepository.findExpiredCreatedReservationIds(any(LocalDateTime.class), any(PageRequest.class)))
                .thenReturn(new PageImpl<>(List.of()));
        new ExpiredOrderReservationScheduler(orderRepository, orderService, providerGateway, 5000)
                .releaseExpiredUnstartedReservations();

        verify(orderRepository).findExpiredUnstartedReservationIds(
                any(LocalDateTime.class), argThat(page -> page.getPageSize() == 500));
    }

    private Order expiredOrder() {
        Order order = new Order();
        order.setTotalAmount(new BigDecimal("100.00"));
        order.setRazorpayOrderId("order_abc123");
        order.setPaymentCreationStatus("CREATED");
        order.setPaymentStatus("PENDING");
        order.setOrderStatus("PENDING");
        order.setStockReserved(true);
        order.setReservationExpiresAt(LocalDateTime.now().minusMinutes(1));
        return order;
    }
}
