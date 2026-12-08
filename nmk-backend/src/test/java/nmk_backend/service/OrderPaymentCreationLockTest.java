package nmk_backend.service;

import nmk_backend.entity.Order;
import nmk_backend.repository.OrderRepository;
import nmk_backend.repository.InventoryLocationRepository;
import nmk_backend.repository.ProductRepository;
import nmk_backend.repository.ProductVariantRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class OrderPaymentCreationLockTest {

    @Mock private OrderRepository orderRepository;
    @Mock private ProductRepository productRepository;
    @Mock private ProductVariantRepository variantRepository;
    @Mock private InventoryLocationRepository locationRepository;
    @Mock private InventoryService inventoryService;
    @Mock private PrescriptionCloudinaryService prescriptionStorage;
    @Mock private CustomerIdentityService customerIdentityService;

    private OrderService service() {
        return new OrderService(orderRepository, productRepository, variantRepository,
                locationRepository, inventoryService, prescriptionStorage, customerIdentityService, "MAIN");
    }

    @Test
    void marksUnexpiredReservedPendingOrderInProgressUnderLock() {
        Order order = new Order();
        order.setPaymentStatus("PENDING");
        order.setOrderStatus("PENDING");
        order.setStockReserved(true);
        order.setReservationExpiresAt(LocalDateTime.now().plusMinutes(10));
        when(orderRepository.findByIdForUpdate(7L)).thenReturn(Optional.of(order));

        service().markPaymentCreationInProgress(7L);

        assertEquals("IN_PROGRESS", order.getPaymentCreationStatus());
        verify(orderRepository).saveAndFlush(order);
    }

    @Test
    void refusesToStartPaymentAfterReservationExpiry() {
        Order order = new Order();
        order.setPaymentStatus("PENDING");
        order.setOrderStatus("PENDING");
        order.setStockReserved(true);
        order.setReservationExpiresAt(LocalDateTime.now().minusSeconds(1));
        when(orderRepository.findByIdForUpdate(7L)).thenReturn(Optional.of(order));

        assertThrows(IllegalStateException.class,
                () -> service().markPaymentCreationInProgress(7L));
        verify(orderRepository, never()).saveAndFlush(any());
    }

    @Test
    void refusesToRestartPaymentCreation() {
        Order order = new Order();
        order.setPaymentStatus("PENDING");
        order.setOrderStatus("PENDING");
        order.setStockReserved(true);
        order.setPaymentCreationStatus("IN_PROGRESS");
        order.setReservationExpiresAt(LocalDateTime.now().plusMinutes(10));
        when(orderRepository.findByIdForUpdate(7L)).thenReturn(Optional.of(order));

        assertThrows(IllegalStateException.class,
                () -> service().markPaymentCreationInProgress(7L));
        verify(orderRepository, never()).saveAndFlush(any());
    }
}
