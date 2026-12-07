package nmk_backend.service;

import nmk_backend.dto.CreateOrderRequest;
import nmk_backend.dto.OrderItemRequest;
import nmk_backend.entity.Order;
import nmk_backend.repository.InventoryLocationRepository;
import nmk_backend.repository.OrderRepository;
import nmk_backend.repository.ProductRepository;
import nmk_backend.repository.ProductVariantRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class OrderServiceCheckoutIdempotencyTest {

    @Mock
    private OrderRepository orderRepository;
    @Mock
    private ProductRepository productRepository;
    @Mock
    private ProductVariantRepository variantRepository;
    @Mock
    private InventoryLocationRepository locationRepository;
    @Mock
    private InventoryService inventoryService;

    private OrderService orderService;

    @BeforeEach
    void setUp() {
        orderService = new OrderService(
                orderRepository,
                productRepository,
                variantRepository,
                locationRepository,
                inventoryService,
                "MAIN"
        );
    }

    @Test
    void identicalCheckoutKeyAndPayloadReturnTheExistingOrderWithoutReservingAgain() {
        CreateOrderRequest request = request("checkout-key-123456", "Customer A");
        Order existing = new Order();
        existing.setCheckoutIdempotencyKey(request.getCheckoutIdempotencyKey());
        existing.setCheckoutRequestFingerprint(OrderService.checkoutRequestFingerprint(request));
        when(orderRepository.findByCheckoutIdempotencyKey(request.getCheckoutIdempotencyKey()))
                .thenReturn(Optional.of(existing));

        Order result = orderService.createPendingOrder(request);

        assertSame(existing, result);
        verify(orderRepository, times(1)).findByCheckoutIdempotencyKey(request.getCheckoutIdempotencyKey());
        verifyNoInteractions(locationRepository, productRepository, variantRepository, inventoryService);
    }

    @Test
    void reusingCheckoutKeyWithDifferentPayloadIsRejectedBeforeAnyReservation() {
        CreateOrderRequest original = request("checkout-key-123456", "Customer A");
        Order existing = new Order();
        existing.setCheckoutIdempotencyKey(original.getCheckoutIdempotencyKey());
        existing.setCheckoutRequestFingerprint(OrderService.checkoutRequestFingerprint(original));
        when(orderRepository.findByCheckoutIdempotencyKey(original.getCheckoutIdempotencyKey()))
                .thenReturn(Optional.of(existing));

        CreateOrderRequest changed = request("checkout-key-123456", "Customer B");

        assertThrows(ResponseStatusException.class,
                () -> orderService.createPendingOrder(changed));
        verifyNoInteractions(locationRepository, productRepository, variantRepository, inventoryService);
    }

    private CreateOrderRequest request(String key, String customerName) {
        CreateOrderRequest request = new CreateOrderRequest();
        request.setCheckoutIdempotencyKey(key);
        request.setCustomerName(customerName);
        request.setEmail("customer@example.com");
        request.setPhone("9876543210");
        request.setAddress("1 Test Street");
        request.setCity("Chennai");
        request.setState("Tamil Nadu");
        request.setPincode("600001");
        request.setItems(List.of(new OrderItemRequest()));
        return request;
    }
}
