
package nmk_backend.controller;

import nmk_backend.dto.CreateCheckoutResponse;
import nmk_backend.dto.CreateOrderRequest;
import nmk_backend.entity.Order;
import nmk_backend.repository.OrderRepository;
import nmk_backend.service.OrderService;
import nmk_backend.service.RazorpayService;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class OrderControllerTest {

    @Mock
    private OrderService orderService;

    @Mock
    private OrderRepository orderRepository;

    @Mock
    private RazorpayService razorpayService;

    @Mock
    private Order pendingOrder;

    @InjectMocks
    private OrderController orderController;

    private CreateOrderRequest request;

    @BeforeEach
    void setUp() {
        request = new CreateOrderRequest();
        lenient().when(pendingOrder.getPaymentCreationStatus()).thenReturn("NOT_STARTED");
        lenient().when(pendingOrder.getOrderStatus()).thenReturn("PENDING");
        lenient().when(pendingOrder.getPaymentStatus()).thenReturn("PENDING");
    }

    @Test
    void checkoutReturns503WhenCredentialsAreMissing() throws Exception {

        doThrow(new IllegalStateException("Credentials missing"))
                .when(razorpayService)
                .requirePaymentCredentials();

        ResponseEntity<?> response =
                orderController.createCheckout(request);

        assertEquals(
                HttpStatus.SERVICE_UNAVAILABLE,
                response.getStatusCode()
        );

        verifyNoInteractions(orderService);
        verifyNoInteractions(orderRepository);

        verify(razorpayService, never()).createOrder(anyInt());
    }

    @Test
    void retryWithCreatedCheckoutReusesExistingRazorpayOrder() throws Exception {
        when(orderService.createPendingOrder(request)).thenReturn(pendingOrder);
        when(pendingOrder.getTotalAmount()).thenReturn(new BigDecimal("250.00"));
        when(pendingOrder.getId()).thenReturn(31L);
        when(pendingOrder.getPaymentCreationStatus()).thenReturn("CREATED");
        when(pendingOrder.getRazorpayOrderId()).thenReturn("order_existing_123");
        when(razorpayService.getKeyId()).thenReturn("rzp_test_key");

        ResponseEntity<?> response = orderController.createCheckout(request);

        assertEquals(HttpStatus.OK, response.getStatusCode());
        CreateCheckoutResponse body = (CreateCheckoutResponse) response.getBody();
        assertNotNull(body);
        assertEquals(31L, body.getDatabaseOrderId());
        assertEquals("order_existing_123", body.getRazorpayOrderId());
        assertEquals(25000, body.getAmount());
        verify(orderService, never()).markPaymentCreationInProgress(anyLong());
        verify(razorpayService, never()).createOrder(anyInt());
        verify(orderRepository, never()).saveAndFlush(any());
        verify(orderService, never()).releaseReservation(anyLong());
    }

    @Test
    void cancelledCheckoutWithReleasedStockCanBeReplacedByANewCheckoutKey() throws Exception {
        when(orderService.createPendingOrder(request)).thenReturn(pendingOrder);
        when(pendingOrder.getTotalAmount()).thenReturn(new BigDecimal("250.00"));
        when(pendingOrder.getOrderStatus()).thenReturn("CANCELLED");
        when(pendingOrder.getPaymentStatus()).thenReturn("FAILED");
        when(pendingOrder.isStockReserved()).thenReturn(false);

        ResponseEntity<?> response = orderController.createCheckout(request);

        assertEquals(HttpStatus.CONFLICT, response.getStatusCode());
        assertInstanceOf(java.util.Map.class, response.getBody());
        assertEquals("CHECKOUT_CLOSED",
                ((java.util.Map<?, ?>) response.getBody()).get("code"));
        verify(orderService, never()).markPaymentCreationInProgress(anyLong());
        verify(razorpayService, never()).createOrder(anyInt());
        verify(orderService, never()).releaseReservation(anyLong());
    }

    @Test
    void retryWithPaymentCreationInProgressDoesNotCreateAnotherProviderOrder() throws Exception {
        when(orderService.createPendingOrder(request)).thenReturn(pendingOrder);
        when(pendingOrder.getTotalAmount()).thenReturn(new BigDecimal("250.00"));
        when(pendingOrder.getPaymentCreationStatus()).thenReturn("IN_PROGRESS");

        ResponseEntity<?> response = orderController.createCheckout(request);

        assertEquals(HttpStatus.CONFLICT, response.getStatusCode());
        verify(orderService, never()).markPaymentCreationInProgress(anyLong());
        verify(razorpayService, never()).createOrder(anyInt());
        verify(orderService, never()).releaseReservation(anyLong());
    }

    @Test
    void checkoutReleasesStockWhenAmountIsInvalid() throws Exception {

        when(orderService.createPendingOrder(request))
                .thenReturn(pendingOrder);

        when(pendingOrder.getTotalAmount())
                .thenReturn(BigDecimal.ZERO);

        when(pendingOrder.getId())
                .thenReturn(10L);

        ResponseEntity<?> response =
                orderController.createCheckout(request);

        assertEquals(
                HttpStatus.BAD_REQUEST,
                response.getStatusCode()
        );

        verify(orderService).releaseReservation(10L);

        verify(orderRepository, never())
                .saveAndFlush(any());

        verify(razorpayService, never())
                .createOrder(anyInt());
    }
    @Test
    void checkoutReleasesStockWhenAmountHasFractionalPaise()
            throws Exception {

        when(orderService.createPendingOrder(request))
                .thenReturn(pendingOrder);

        when(pendingOrder.getTotalAmount())
                .thenReturn(new BigDecimal("100.001"));

        when(pendingOrder.getId())
                .thenReturn(11L);

        ResponseEntity<?> response =
                orderController.createCheckout(request);

        assertEquals(
                HttpStatus.INTERNAL_SERVER_ERROR,
                response.getStatusCode()
        );

        verify(orderService).releaseReservation(11L);

        verify(orderRepository, never())
                .saveAndFlush(any());

        verify(razorpayService, never())
                .createOrder(anyInt());
    }

    @Test
    void checkoutReleasesStockWhenInProgressStatusCannotBeSaved()
            throws Exception {

        when(orderService.createPendingOrder(request))
                .thenReturn(pendingOrder);

        when(pendingOrder.getTotalAmount())
                .thenReturn(new BigDecimal("100.00"));

        when(pendingOrder.getId())
                .thenReturn(15L);

        doThrow(new RuntimeException("Database unavailable"))
                .when(orderService).markPaymentCreationInProgress(15L);

        ResponseEntity<?> response =
                orderController.createCheckout(request);

        assertEquals(
                HttpStatus.INTERNAL_SERVER_ERROR,
                response.getStatusCode()
        );

        verify(orderService).markPaymentCreationInProgress(15L);

        verify(orderService).releaseReservation(15L);

        verify(razorpayService, never())
                .createOrder(anyInt());
    }

    @Test
    void checkoutRetainsStockWhenRazorpayCallFails() throws Exception {

        when(orderService.createPendingOrder(request))
                .thenReturn(pendingOrder);

        when(pendingOrder.getTotalAmount())
                .thenReturn(new BigDecimal("100.00"));

        when(pendingOrder.getId())
                .thenReturn(20L);

        when(razorpayService.createOrder(10000))
                .thenThrow(new RuntimeException("Provider unavailable"));

        ResponseEntity<?> response =
                orderController.createCheckout(request);

        assertEquals(
                HttpStatus.BAD_GATEWAY,
                response.getStatusCode()
        );

        verify(pendingOrder)
                .setPaymentCreationStatus("IN_PROGRESS");

        verify(orderService).markPaymentCreationInProgress(20L);
        verify(orderRepository, never()).saveAndFlush(pendingOrder);

        verify(orderService, never())
                .releaseReservation(anyLong());

        verify(orderRepository, never())
                .save(any());
    }

    @Test
    void checkoutSavesRazorpayOrderAndMarksCreationAsCompleted()
            throws Exception {

        when(orderService.createPendingOrder(request))
                .thenReturn(pendingOrder);

        when(pendingOrder.getTotalAmount())
                .thenReturn(new BigDecimal("250.00"));

        when(pendingOrder.getId())
                .thenReturn(30L);

        com.razorpay.Order razorpayOrder =
                mock(com.razorpay.Order.class);

        when(razorpayService.createOrder(25000))
                .thenReturn(razorpayOrder);

        when(razorpayOrder.get("id"))
                .thenReturn("order_test_123");

        when(orderService.markRazorpayOrderCreated(30L, "order_test_123"))
                .thenReturn(pendingOrder);

        when(razorpayService.getKeyId())
                .thenReturn("rzp_test_key");

        ResponseEntity<?> response =
                orderController.createCheckout(request);

        assertEquals(
                HttpStatus.OK,
                response.getStatusCode()
        );

        assertInstanceOf(
                CreateCheckoutResponse.class,
                response.getBody()
        );

        CreateCheckoutResponse body =
                (CreateCheckoutResponse) response.getBody();

        assertEquals(30L, body.getDatabaseOrderId());
        assertEquals("order_test_123", body.getRazorpayOrderId());
        assertEquals(25000, body.getAmount());
        assertEquals("INR", body.getCurrency());
        assertEquals("rzp_test_key", body.getKeyId());

        verify(pendingOrder)
                .setPaymentCreationStatus("IN_PROGRESS");

        verify(pendingOrder)
                .setRazorpayOrderId("order_test_123");

        verify(pendingOrder)
                .setPaymentCreationStatus("CREATED");

        verify(orderService).markPaymentCreationInProgress(30L);
        verify(orderRepository, times(1)).saveAndFlush(pendingOrder);

        verify(orderService, never())
                .releaseReservation(anyLong());
    }
}
