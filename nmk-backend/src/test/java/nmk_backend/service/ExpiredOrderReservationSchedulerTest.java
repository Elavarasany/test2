package nmk_backend.service;

import nmk_backend.repository.OrderRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;

import java.time.LocalDateTime;
import java.util.List;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class ExpiredOrderReservationSchedulerTest {

    @Mock
    private OrderRepository orderRepository;

    @Mock
    private OrderService orderService;

    @Test
    void cancelsOnlyIdsReturnedBySafeExpiredUnstartedQuery() {
        when(orderRepository.findExpiredUnstartedReservationIds(
                any(LocalDateTime.class), any(PageRequest.class)))
                .thenReturn(new PageImpl<>(List.of(11L, 12L)));

        ExpiredOrderReservationScheduler scheduler =
                new ExpiredOrderReservationScheduler(orderRepository, orderService, 100);

        scheduler.releaseExpiredUnstartedReservations();

        verify(orderService).cancelPendingOrder(11L);
        verify(orderService).cancelPendingOrder(12L);
        verifyNoMoreInteractions(orderService);
    }

    @Test
    void continuesWhenOneReservationCannotBeReleased() {
        when(orderRepository.findExpiredUnstartedReservationIds(
                any(LocalDateTime.class), any(PageRequest.class)))
                .thenReturn(new PageImpl<>(List.of(21L, 22L)));
        doThrow(new IllegalStateException("State changed"))
                .when(orderService).cancelPendingOrder(21L);

        ExpiredOrderReservationScheduler scheduler =
                new ExpiredOrderReservationScheduler(orderRepository, orderService, 100);

        scheduler.releaseExpiredUnstartedReservations();

        verify(orderService).cancelPendingOrder(21L);
        verify(orderService).cancelPendingOrder(22L);
    }

    @Test
    void clampsConfiguredBatchSize() {
        ExpiredOrderReservationScheduler scheduler =
                new ExpiredOrderReservationScheduler(orderRepository, orderService, 5000);
        when(orderRepository.findExpiredUnstartedReservationIds(
                any(LocalDateTime.class), any(PageRequest.class)))
                .thenReturn(new PageImpl<>(List.of()));

        scheduler.releaseExpiredUnstartedReservations();

        verify(orderRepository).findExpiredUnstartedReservationIds(
                any(LocalDateTime.class), argThat(page -> page.getPageSize() == 500));
    }
}
