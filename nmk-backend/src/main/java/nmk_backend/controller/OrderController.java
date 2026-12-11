
package nmk_backend.controller;

import nmk_backend.dto.CreateOrderRequest;
import nmk_backend.dto.CreateCheckoutResponse;
import nmk_backend.entity.Order;
import nmk_backend.repository.OrderRepository;
import nmk_backend.service.OrderService;
import nmk_backend.service.RazorpayService;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import jakarta.validation.Valid;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.math.RoundingMode;
import java.util.Map;

@RestController
@RequestMapping("/api/orders")
public class OrderController {

    private static final Logger log = LoggerFactory.getLogger(OrderController.class);

    private final OrderService orderService;
    private final OrderRepository orderRepository;
    private final RazorpayService razorpayService;

    public OrderController(
            OrderService orderService,
            OrderRepository orderRepository,
            RazorpayService razorpayService) {

        this.orderService = orderService;
        this.orderRepository = orderRepository;
        this.razorpayService = razorpayService;
    }

    @PostMapping("/checkout")
    public ResponseEntity<?> createCheckout(
            @Valid @RequestBody CreateOrderRequest request) {

        // PHASE 1:
        // Verify Razorpay credentials before reserving stock.
        try {
            razorpayService.requirePaymentCredentials();

        } catch (IllegalStateException e) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                    .body(Map.of(
                            "message",
                            "Online payment is temporarily unavailable"
                    ));
        }

        Order order = null;
        int amountInPaise;

        // PHASE 2:
        // Create pending order and reserve stock.
        // Razorpay has not been called yet, so failures are safe to release.
        try {
            order = orderService.createPendingOrder(request);

            amountInPaise = order.getTotalAmount()
                    .setScale(2, RoundingMode.UNNECESSARY)
                    .movePointRight(2)
                    .intValueExact();

            if (amountInPaise <= 0) {
                throw new IllegalArgumentException(
                        "Invalid payment amount"
                );
            }

        } catch (ResponseStatusException e) {
            return ResponseEntity.status(e.getStatusCode()).body(
                    Map.of("message", e.getReason() == null ? "Checkout conflicts with an existing order." : e.getReason())
            );

        } catch (IllegalArgumentException e) {
            releaseStockAfterFailure(order);

            return ResponseEntity.badRequest().body(
                    Map.of("message", e.getMessage())
            );

        } catch (Exception e) {
            log.error("Checkout preparation failed; orderId={}, exceptionType={}",
                    order == null ? null : order.getId(), e.getClass().getSimpleName());

            releaseStockAfterFailure(order);

            return ResponseEntity.internalServerError().body(
                    Map.of("message", "Unable to prepare checkout")
            );
        }

        // A retry with the same checkout key must reuse a confirmed provider order,
        // never create another provider order or reserve the same cart again.
        if (!"PENDING".equalsIgnoreCase(order.getOrderStatus())
                || !"PENDING".equalsIgnoreCase(order.getPaymentStatus())) {
            if (!order.isStockReserved()
                    && "CANCELLED".equalsIgnoreCase(order.getOrderStatus())
                    && "FAILED".equalsIgnoreCase(order.getPaymentStatus())) {
                return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of(
                        "code", "CHECKOUT_CLOSED",
                        "message", "The previous checkout was cancelled and its stock reservation was released. Submit again to start a fresh checkout."
                ));
            }
            return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of(
                    "message", "This checkout is no longer pending. Refresh your orders before trying again."
            ));
        }
        String creationStatus = order.getPaymentCreationStatus();
        if ("CREATED".equalsIgnoreCase(creationStatus)) {
            if (order.getRazorpayOrderId() == null || order.getRazorpayOrderId().isBlank()) {
                return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of(
                        "message", "The previous payment setup needs review. Do not start another payment; contact support."
                ));
            }
            return ResponseEntity.ok(new CreateCheckoutResponse(
                    order.getId(), order.getRazorpayOrderId(), amountInPaise,
                    "INR", razorpayService.getKeyId()
            ));
        }
        if ("IN_PROGRESS".equalsIgnoreCase(creationStatus)) {
            return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of(
                    "message", "The previous payment setup is still being reconciled. Do not retry with a new checkout."
            ));
        }
        if (!"NOT_STARTED".equalsIgnoreCase(creationStatus)) {
            return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of(
                    "message", "This checkout is not eligible for another payment attempt."
            ));
        }

        // PHASE 3:
        // Persist IN_PROGRESS BEFORE making the external Razorpay request.
        // If this fails, Razorpay has not been called, so stock can be released.
        try {
            orderService.markPaymentCreationInProgress(order.getId());
            order.setPaymentCreationStatus("IN_PROGRESS");

        } catch (Exception e) {
            log.error("Could not persist payment creation status; orderId={}, exceptionType={}",
                    order.getId(), e.getClass().getSimpleName());

            try {
                Order current = orderRepository.findById(order.getId()).orElse(order);
                if ("CREATED".equalsIgnoreCase(current.getPaymentCreationStatus())
                        && current.getRazorpayOrderId() != null
                        && !current.getRazorpayOrderId().isBlank()) {
                    return ResponseEntity.ok(new CreateCheckoutResponse(
                            current.getId(), current.getRazorpayOrderId(), amountInPaise,
                            "INR", razorpayService.getKeyId()
                    ));
                }
                if ("IN_PROGRESS".equalsIgnoreCase(current.getPaymentCreationStatus())) {
                    return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of(
                            "message", "Another request is already preparing this payment. Retry this same checkout shortly."
                    ));
                }
            } catch (Exception lookupFailure) {
                log.warn("Could not reload checkout state after payment-creation claim conflict; orderId={}, exceptionType={}",
                        order.getId(), lookupFailure.getClass().getSimpleName());
            }

            releaseStockAfterFailure(order);

            return ResponseEntity.internalServerError()
                    .body(Map.of(
                            "message",
                            "Unable to prepare payment. Please try again."
                    ));
        }

        // PHASE 4:
        // Razorpay request begins here.
        //
        // IMPORTANT:
        // From this point onward, an exception may mean Razorpay
        // created an order even if our application did not receive
        // or save its response.
        //
        // NEVER release stock automatically after this point.
        // IN_PROGRESS remains available for manual reconciliation.
        try {
            com.razorpay.Order razorpayOrder =
                    razorpayService.createOrder(amountInPaise);

            String razorpayOrderId = razorpayOrder.get("id");

            if (razorpayOrderId == null || razorpayOrderId.isBlank()) {
                throw new IllegalStateException(
                        "Razorpay returned an invalid order ID"
                );
            }

            // Persist under the same row lock used by expiry. If the 15-minute
            // reservation has already expired, this throws and the provider ID
            // is never returned to the browser.
            order = orderService.markRazorpayOrderCreated(order.getId(), razorpayOrderId);

            CreateCheckoutResponse response =
                    new CreateCheckoutResponse(
                            order.getId(),
                            razorpayOrderId,
                            amountInPaise,
                            "INR",
                            razorpayService.getKeyId()
                    );

            return ResponseEntity.ok(response);

        } catch (Exception e) {
            // Log provider exception details for diagnosis without logging credentials
            // or the full checkout request payload.
            log.error(
                    "Razorpay checkout result requires review; orderId={}, exceptionType={}, message={}",
                    order.getId(),
                    e.getClass().getSimpleName(),
                    e.getMessage(),
                    e
            );

            // If the expiry worker won the row-lock race, the checkout is
            // already closed and stock has been released. Tell the browser to
            // discard this idempotency key instead of reporting a false review state.
            try {
                Order current = orderRepository.findById(order.getId()).orElse(order);
                if (!current.isStockReserved()
                        && "CANCELLED".equalsIgnoreCase(current.getOrderStatus())
                        && "FAILED".equalsIgnoreCase(current.getPaymentStatus())) {
                    return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of(
                            "code", "CHECKOUT_CLOSED",
                            "message", "This checkout expired before payment setup completed. Its stock reservation was released. Submit again to start a fresh checkout."
                    ));
                }
            } catch (Exception lookupFailure) {
                log.warn("Could not reload checkout state after provider response failure; orderId={}, exceptionType={}",
                        order.getId(), lookupFailure.getClass().getSimpleName());
            }

            // If the provider request may have created an order while the local
            // outcome is still ambiguous, retain the reservation for review.
            return ResponseEntity.status(HttpStatus.BAD_GATEWAY)
                    .body(Map.of(
                            "message",
                            "Payment setup could not be confirmed. "
                                    + "Your order is retained for payment review. "
                                    + "Please contact support before retrying."
                    ));
        }
    }

    private void releaseStockAfterFailure(Order order) {

        if (order == null) {
            return;
        }

        try {
            orderService.releaseReservation(order.getId());

        } catch (Exception e) {
            log.error("Could not release stock reservation; orderId={}, exceptionType={}",
                    order.getId(), e.getClass().getSimpleName());
        }
    }
}
