
package nmk_backend.controller;
import nmk_backend.dto.AdminOrderItemResponse;
import nmk_backend.dto.PrescriptionResponseSanitizer;
import nmk_backend.service.OrderService;
import nmk_backend.service.OnlineOrderWhatsAppService;
import nmk_backend.dto.DispatchOrderRequest;
import nmk_backend.service.AdminActionAuthorizationService;
import nmk_backend.service.AdminLocationAccessService;
import org.springframework.security.core.Authentication;

import nmk_backend.dto.UpdateDeliveryDetailsRequest;
import nmk_backend.dto.CreateRazorpayRefundRequest;
import nmk_backend.service.RazorpayRefundRequestService;
import nmk_backend.service.RazorpayRefundInitiationService;
import nmk_backend.service.SmsService;
import nmk_backend.dto.AdminOrderResponse;
import nmk_backend.dto.AdminCustomerSummaryResponse;
import nmk_backend.dto.UpdateOrderStatusRequest;
import nmk_backend.entity.Order;
import nmk_backend.entity.OrderItem;
import nmk_backend.service.PrescriptionImageKitService;
import nmk_backend.repository.OrderRepository;
import nmk_backend.repository.OrderRefundRepository;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.http.HttpStatus;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import jakarta.validation.Valid;

import java.util.List;
import java.util.Map;
import java.util.Set;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

@RestController
@RequestMapping("/api/admin/orders")
public class AdminOrderController {

    private static final Logger log = LoggerFactory.getLogger(AdminOrderController.class);

    private final AdminActionAuthorizationService authorizationService;
    private final AdminLocationAccessService locationAccessService;
    private final SmsService smsService;
    private final OnlineOrderWhatsAppService onlineOrderWhatsAppService;

    private final OrderRepository orderRepository;
    private final OrderRefundRepository orderRefundRepository;
    private final OrderService orderService;
    private final PrescriptionImageKitService prescriptionStorage;
    private final RazorpayRefundRequestService refundRequestService;
    private final RazorpayRefundInitiationService refundInitiationService;
    private final String publicUrl;

    private static final Set<String> ALLOWED_STATUSES = Set.of(
            "PENDING",
            "CONFIRMED",
            "SHIPPED",
            "OUT_FOR_DELIVERY",
            "DELIVERED",
            "CANCELLED"
    );

    @org.springframework.beans.factory.annotation.Autowired
    public AdminOrderController(
            OrderRepository orderRepository,
            OrderRefundRepository orderRefundRepository,
            OrderService orderService,
            SmsService smsService,
            AdminActionAuthorizationService authorizationService,
            AdminLocationAccessService locationAccessService,
            PrescriptionImageKitService prescriptionStorage,
            RazorpayRefundRequestService refundRequestService,
            RazorpayRefundInitiationService refundInitiationService,
            OnlineOrderWhatsAppService onlineOrderWhatsAppService,
            @Value("${app.public-url:http://localhost:5173}") String publicUrl
    ) {
        this.orderRepository = orderRepository;
        this.orderRefundRepository = orderRefundRepository;
        this.orderService = orderService;
        this.prescriptionStorage = prescriptionStorage;
        this.refundRequestService = refundRequestService;
        this.refundInitiationService = refundInitiationService;
        this.smsService = smsService;
        this.onlineOrderWhatsAppService = onlineOrderWhatsAppService;
        this.authorizationService = authorizationService;
        this.locationAccessService = locationAccessService;
        this.publicUrl = publicUrl.replaceAll("/+$", "");
    }

    // Preserve the original constructor signature for existing controller tests.
    public AdminOrderController(OrderRepository orderRepository, OrderRefundRepository orderRefundRepository,
            OrderService orderService, SmsService smsService, AdminActionAuthorizationService authorizationService,
            AdminLocationAccessService locationAccessService, PrescriptionImageKitService prescriptionStorage,
            RazorpayRefundRequestService refundRequestService, RazorpayRefundInitiationService refundInitiationService,
            @Value("${app.public-url:http://localhost:5173}") String publicUrl) {
        this.orderRepository=orderRepository; this.orderRefundRepository=orderRefundRepository; this.orderService=orderService;
        this.smsService=smsService; this.authorizationService=authorizationService; this.locationAccessService=locationAccessService;
        this.prescriptionStorage=prescriptionStorage; this.refundRequestService=refundRequestService;
        this.refundInitiationService=refundInitiationService; this.onlineOrderWhatsAppService=null;
        this.publicUrl=publicUrl.replaceAll("/+$","");
    }

    // Retain the previous constructor for existing focused unit tests.
    public AdminOrderController(
            OrderRepository orderRepository,
            OrderRefundRepository orderRefundRepository,
            OrderService orderService,
            SmsService smsService,
            AdminActionAuthorizationService authorizationService,
            PrescriptionImageKitService prescriptionStorage,
            RazorpayRefundRequestService refundRequestService,
            RazorpayRefundInitiationService refundInitiationService,
            @Value("${app.public-url:http://localhost:5173}") String publicUrl
    ) {
        this.orderRepository = orderRepository;
        this.orderRefundRepository = orderRefundRepository;
        this.orderService = orderService;
        this.prescriptionStorage = prescriptionStorage;
        this.refundRequestService = refundRequestService;
        this.refundInitiationService = refundInitiationService;
        this.smsService = smsService;
        this.onlineOrderWhatsAppService = null;
        this.authorizationService = authorizationService;
        this.locationAccessService = null;
        this.publicUrl = publicUrl.replaceAll("/+$", "");
    }

    // Get customer orders in bounded pages. Page IDs first, then fetch item graphs
    // for only those IDs to avoid collection-fetch pagination in Hibernate.
    @GetMapping
    @Transactional(readOnly = true)
    public ResponseEntity<?> getAllOrders(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "25") int size,
            @RequestParam(required = false) String search,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String startDate,
            @RequestParam(required = false) String endDate
    ) {
        if (page < 0 || size < 1 || size > 100) {
            return ResponseEntity.badRequest().body(Map.of(
                    "message", "Page must be non-negative and size must be between 1 and 100"
            ));
        }

        String normalizedSearch = search == null || search.isBlank() ? null : search.trim();
        Long exactOrderId = null;
        if (normalizedSearch != null && normalizedSearch.startsWith("#")) {
            try {
                exactOrderId = Long.parseLong(normalizedSearch.substring(1).trim());
                if (exactOrderId <= 0) throw new NumberFormatException("non-positive order ID");
                normalizedSearch = null;
            } catch (NumberFormatException invalidOrderId) {
                return ResponseEntity.badRequest().body(Map.of("message", "Enter a valid order number after #"));
            }
        }
        if (normalizedSearch != null && normalizedSearch.length() > 100) {
            return ResponseEntity.badRequest().body(Map.of("message", "Search must be 100 characters or fewer"));
        }

        String normalizedStatus = status == null || status.isBlank()
                || "ALL".equalsIgnoreCase(status.trim())
                ? null : status.trim().toUpperCase(java.util.Locale.ROOT);
        if (normalizedStatus != null && !ALLOWED_STATUSES.contains(normalizedStatus)) {
            return ResponseEntity.badRequest().body(Map.of("message", "Invalid order status filter"));
        }

        java.time.LocalDate start;
        java.time.LocalDate end;
        try {
            start = startDate == null || startDate.isBlank() ? null : java.time.LocalDate.parse(startDate.trim());
            end = endDate == null || endDate.isBlank() ? null : java.time.LocalDate.parse(endDate.trim());
        } catch (java.time.format.DateTimeParseException invalidDate) {
            return ResponseEntity.badRequest().body(Map.of("message", "Dates must use YYYY-MM-DD format"));
        }
        if (start != null && end != null && end.isBefore(start)) {
            return ResponseEntity.badRequest().body(Map.of("message", "End date must be on or after the start date"));
        }

        java.time.LocalDateTime startAt = start == null ? null : start.atStartOfDay();
        java.time.LocalDateTime endExclusive = end == null ? null : end.plusDays(1).atStartOfDay();
        Page<Long> idPage = orderRepository.findFilteredOrderIds(
                normalizedSearch, exactOrderId, normalizedStatus, startAt, endExclusive,
                PageRequest.of(page, size)
        );
        return ResponseEntity.ok(toOrderResponsePage(idPage));
    }

    @GetMapping("/customers/history")
    @Transactional(readOnly = true)
    public ResponseEntity<?> getCustomerOrderHistory(
            @RequestParam(required = false) String email,
            @RequestParam(required = false) String phone,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "25") int size
    ) {
        if (page < 0 || size < 1 || size > 100) {
            return ResponseEntity.badRequest().body(Map.of(
                    "message", "Page must be non-negative and size must be between 1 and 100"
            ));
        }
        String normalizedEmail = email == null || email.isBlank()
                ? null : email.trim().toLowerCase(java.util.Locale.ROOT);
        String normalizedPhone = phone == null || phone.isBlank() ? null : phone.trim();
        if (normalizedEmail == null && normalizedPhone == null) {
            return ResponseEntity.badRequest().body(Map.of("message", "A customer email or phone is required"));
        }
        if (normalizedEmail != null) normalizedPhone = null;

        Page<Long> idPage;
        if (normalizedEmail != null) {
            Pageable pageable = PageRequest.of(
                    page, size, Sort.by(Sort.Order.desc("orderDate"), Sort.Order.desc("id"))
            );
            idPage = orderRepository.findCustomerOrderIds(normalizedEmail, null, pageable);
        } else {
            String digits;
            try {
                digits = normalizeIndianMobile(normalizedPhone);
            } catch (IllegalArgumentException invalidPhone) {
                return ResponseEntity.badRequest().body(Map.of("message", invalidPhone.getMessage()));
            }
            idPage = orderRepository.findCustomerOrderIdsByPhoneLastTen(
                    digits, PageRequest.of(page, size)
            );
        }
        return ResponseEntity.ok(toOrderResponsePage(idPage));
    }

    private Page<AdminOrderResponse> toOrderResponsePage(Page<Long> idPage) {
        if (idPage.isEmpty()) {
            return new PageImpl<>(List.of(), idPage.getPageable(), idPage.getTotalElements());
        }
        Map<Long, Order> ordersById = orderRepository.findWithItemsByIdIn(idPage.getContent())
                .stream()
                .collect(java.util.stream.Collectors.toMap(Order::getId, order -> order));
        List<AdminOrderResponse> content = idPage.getContent().stream()
                .map(ordersById::get)
                .filter(java.util.Objects::nonNull)
                .map(this::convertToResponse)
                .toList();
        return new PageImpl<>(content, idPage.getPageable(), idPage.getTotalElements());
    }

    // Get customer summaries without loading every order and item into memory.
    @GetMapping("/customers")
    @Transactional(readOnly = true)
    public ResponseEntity<?> getAllCustomers(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "25") int size
    ) {
        if (page < 0 || size < 1 || size > 100) {
            return ResponseEntity.badRequest().body(Map.of(
                    "message", "Page must be non-negative and size must be between 1 and 100"
            ));
        }

        Page<AdminCustomerSummaryResponse> customers = orderRepository
                .findCustomerSummaries(PageRequest.of(page, size))
                .map(AdminCustomerSummaryResponse::from);
        return ResponseEntity.ok(customers);
    }

    @GetMapping("/{orderId}/items/{itemId}/prescription")
    @Transactional(readOnly = true)
    public ResponseEntity<?> getPrescriptionAccess(
            @PathVariable Long orderId,
            @PathVariable Long itemId,
            Authentication authentication
    ) {
        if (orderId == null || orderId <= 0 || itemId == null || itemId <= 0) {
            return ResponseEntity.badRequest().body(Map.of("message", "Invalid order or item."));
        }
        if (authentication == null || !authentication.isAuthenticated()
                || authentication.getName() == null || authentication.getName().isBlank()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(Map.of("message", "Staff authentication is required."));
        }
        Order order = orderRepository.findWithItemsByIdIn(List.of(orderId))
                .stream().filter(candidate -> orderId.equals(candidate.getId()))
                .findFirst().orElse(null);
        if (order == null) {
            return ResponseEntity.notFound().build();
        }

        String role = authentication.getAuthorities().stream()
                .map(org.springframework.security.core.GrantedAuthority::getAuthority)
                .filter(authority -> authority.startsWith("ROLE_"))
                .map(authority -> authority.substring(5))
                .findFirst().orElse("");
        if (!"ADMIN".equalsIgnoreCase(role)) {
            // Orders without a location snapshot cannot safely be exposed to location-scoped staff.
            if (order.getInventoryLocationId() == null || locationAccessService == null) {
                return ResponseEntity.status(HttpStatus.FORBIDDEN)
                        .body(Map.of("message", "You are not authorized to access this prescription."));
            }
            try {
                locationAccessService.assertCanAccess(
                        authentication.getName(), role, order.getInventoryLocationId());
            } catch (IllegalArgumentException denied) {
                return ResponseEntity.status(HttpStatus.FORBIDDEN)
                        .body(Map.of("message", "You are not authorized to access this prescription."));
            }
        }

        OrderItem item = order.getItems().stream()
                .filter(candidate -> itemId.equals(candidate.getId()))
                .findFirst().orElse(null);
        if (item == null || item.getPrescriptionJson() == null || item.getPrescriptionJson().isBlank()) {
            return ResponseEntity.notFound().build();
        }
        try {
            Map<String, Object> prescription = new ObjectMapper().readValue(
                    item.getPrescriptionJson(), new TypeReference<Map<String, Object>>() {});
            if (!"image".equalsIgnoreCase(String.valueOf(prescription.get("mode")))) {
                return ResponseEntity.badRequest().body(Map.of("message", "This item has no uploaded prescription."));
            }
            String fileId = String.valueOf(prescription.getOrDefault("fileId", ""));
            if (!fileId.isBlank()) {
                String url = prescriptionStorage.createPrivateDownloadUrl(prescription);
                return ResponseEntity.ok(Map.of("url", url, "expiresInSeconds", 300));
            }
            return ResponseEntity.notFound().build();
        } catch (Exception exception) {
            log.warn("Prescription access could not be prepared; orderId={}, itemId={}, exceptionType={}",
                    orderId, itemId, exception.getClass().getSimpleName());
            return ResponseEntity.internalServerError().body(Map.of("message", "Unable to open this prescription."));
        }
    }

    @GetMapping("/{orderId}/refunds")
    public ResponseEntity<?> getOrderRefunds(@PathVariable Long orderId) {
        try {
            return ResponseEntity.ok(refundRequestService.listForOrder(orderId));
        } catch (IllegalArgumentException exception) {
            return ResponseEntity.badRequest().body(Map.of("message", exception.getMessage()));
        }
    }

    @PostMapping("/{orderId}/refunds")
    public ResponseEntity<?> initiateOrderRefund(
            @PathVariable Long orderId,
            @Valid @RequestBody CreateRazorpayRefundRequest request,
            @RequestHeader(value = "X-Admin-Action-Authorization", required = false) String authorizationToken,
            Authentication authentication
    ) {
        if (authentication == null || authentication.getName() == null || authentication.getName().isBlank()) {
            return ResponseEntity.status(401).body(Map.of("message", "Admin login required"));
        }
        try {
            authorizationService.consumeAuthorization(
                    authentication.getName(), authorizationToken, "RAZORPAY_REFUND");
        } catch (IllegalArgumentException exception) {
            return ResponseEntity.status(403).body(Map.of("message", exception.getMessage()));
        }

        try {
            var result = refundInitiationService.initiate(orderId, request, authentication.getName());
            return ResponseEntity.status(result.retryWithSameKey()
                    ? HttpStatus.ACCEPTED : HttpStatus.CREATED).body(result);
        } catch (RazorpayRefundInitiationService.RefundProviderRejectedException exception) {
            return ResponseEntity.unprocessableEntity().body(Map.of("message", exception.getMessage()));
        } catch (nmk_backend.exception.PaymentConfigurationException exception) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                    .body(Map.of("message", "Razorpay refund credentials are not configured."));
        } catch (IllegalArgumentException exception) {
            return ResponseEntity.badRequest().body(Map.of("message", exception.getMessage()));
        } catch (IllegalStateException exception) {
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(Map.of("message", exception.getMessage()));
        }
    }

    @DeleteMapping("/clear")
    @Transactional
    public ResponseEntity<?> clearAllOrders(
            @RequestHeader(
                    value = "X-Admin-Action-Authorization",
                    required = false
            ) String authorizationToken,
            Authentication authentication
    ) {
        try {
            if (authentication == null) {
                return ResponseEntity.status(401).body(
                        Map.of("message", "Admin login required")
                );
            }

            authorizationService.consumeAuthorization(
                    authentication.getName(),
                    authorizationToken,
                    "CLEAR_ORDERS"
            );

            if (orderRefundRepository.count() > 0
                    || orderRepository.countOrdersWithFinancialOrReservationState() > 0) {
                return ResponseEntity.status(409).body(Map.of(
                        "message", "Orders with payment-provider records, captured payments, refunds, or active stock reservations cannot be cleared. Preserve them for financial and inventory reconciliation."
                ));
            }

            long deletedCount = orderRepository.count();

            orderRepository.deleteAll();

            return ResponseEntity.ok(Map.of(
                    "message", "All orders deleted successfully",
                    "deletedCount", deletedCount
            ));

        } catch (IllegalArgumentException exception) {
            return ResponseEntity.status(403).body(
                    Map.of("message", exception.getMessage())
            );
        }
    }



    // Update order status with payment and transition validation
    @PutMapping("/{id}/status")
    @Transactional
    public ResponseEntity<?> updateOrderStatus(
            @PathVariable Long id,
            @Valid @RequestBody UpdateOrderStatusRequest request) {

        if (request.status() == null || request.status().isBlank()) {
            return ResponseEntity.badRequest()
                    .body(Map.of("message", "Status is required"));
        }

        String newStatus = request.status().trim().toUpperCase();
        if ("SHIPPED".equals(newStatus)) return ResponseEntity.badRequest().body(Map.of("message", "Use the courier dispatch form to save a tracking URL and queue the dispatch notification."));

        if (!ALLOWED_STATUSES.contains(newStatus)) {
            return ResponseEntity.badRequest()
                    .body(Map.of("message", "Invalid order status"));
        }

        return orderRepository.findByIdForUpdate(id)
                .map(order -> {

                    String currentStatus = order.getOrderStatus();

                    // Admin confirmation is allowed only after Razorpay has verified payment.
                    // The order row lock plus the unique outbox event key prevent duplicate confirmations.
                    if ("CONFIRMED".equals(newStatus)) {
                        if (!"PENDING".equalsIgnoreCase(currentStatus)) {
                            return ResponseEntity.status(409).body(Map.of(
                                    "message", "Only pending orders can be confirmed."
                            ));
                        }
                        if (!"PAID".equalsIgnoreCase(order.getPaymentStatus())) {
                            return ResponseEntity.badRequest().body(Map.of(
                                    "message", "Payment must be verified before confirming this order."
                            ));
                        }
                        if ("PENDING".equalsIgnoreCase(order.getRefundStatus())) {
                            return ResponseEntity.status(409).body(Map.of(
                                    "message", "This order cannot be confirmed while a refund is pending."
                            ));
                        }
                        if (onlineOrderWhatsAppService == null) {
                            return ResponseEntity.status(503).body(Map.of(
                                    "message", "Order WhatsApp notification service is unavailable."
                            ));
                        }
                        order.setOrderStatus("CONFIRMED");
                        if (order.getTrackingToken() == null || order.getTrackingToken().isBlank()) {
                            order.setTrackingToken(java.util.UUID.randomUUID().toString().replace("-", ""));
                        }
                        orderRepository.save(order);
                        onlineOrderWhatsAppService.enqueueOrderConfirmation(order);
                        return ResponseEntity.ok(Map.of(
                                "message", "Order confirmed. WhatsApp confirmation notification queued.",
                                "orderId", order.getId(),
                                "orderStatus", order.getOrderStatus(),
                                "whatsapp", onlineOrderWhatsAppService.status(order.getId())
                        ));
                    }

                    // Do not ship while a provider refund is awaiting its final webhook state.
                    if (Set.of("SHIPPED", "OUT_FOR_DELIVERY", "DELIVERED").contains(newStatus)
                            && "PENDING".equalsIgnoreCase(order.getRefundStatus())) {
                        return ResponseEntity.status(409).body(Map.of(
                                "message", "A provider refund is pending. Wait for Razorpay refund reconciliation before shipping."
                        ));
                    }

                    // Delivery cannot proceed without captured payment
                    if (Set.of(
                            "SHIPPED",
                            "OUT_FOR_DELIVERY",
                            "DELIVERED"
                    ).contains(newStatus)
                            && !"PAID".equalsIgnoreCase(order.getPaymentStatus())) {

                        return ResponseEntity.badRequest()
                                .body(Map.of(
                                        "message",
                                        "Payment must be verified before delivery"
                                ));
                    }

                    // Only unpaid pending orders can be cancelled through this endpoint.
// OrderService handles stock restoration safely.
                    if ("PENDING".equals(currentStatus)
                            && "CANCELLED".equals(newStatus)) {

                        try {
                            orderService.cancelPendingOrder(order.getId());

                            return ResponseEntity.ok(Map.of(
                                    "message", "Pending order cancelled and reserved stock released",
                                    "orderId", order.getId(),
                                    "orderStatus", "CANCELLED"
                            ));

                        } catch (IllegalArgumentException e) {
                            return ResponseEntity.notFound().build();

                        } catch (IllegalStateException e) {
                            return ResponseEntity.badRequest().body(
                                    Map.of("message", e.getMessage())
                            );
                        }
                    }

// Paid orders must not be cancelled without a refund process.
                    if ("CONFIRMED".equals(currentStatus)
                            && "CANCELLED".equals(newStatus)) {

                        String message = "REFUNDED".equalsIgnoreCase(order.getRefundStatus())
                                ? "Provider refund is confirmed. Reconcile stock through an audited inventory adjustment before cancelling the order."
                                : "Paid orders cannot be cancelled through this status action. Initiate the refund with Razorpay; signed provider webhooks update the refund ledger.";
                        return ResponseEntity.badRequest().body(Map.of("message", message));
                    }

                    boolean validTransition = switch (currentStatus) {
                        case "CONFIRMED" ->
                                "SHIPPED".equals(newStatus);

                        case "SHIPPED" ->
                                "OUT_FOR_DELIVERY".equals(newStatus) || "DELIVERED".equals(newStatus);

                        case "OUT_FOR_DELIVERY" ->
                                "DELIVERED".equals(newStatus);

                        default -> false;
                    };

                    if (!validTransition) {
                        return ResponseEntity.badRequest()
                                .body(Map.of(
                                        "message",
                                        "Invalid status transition: "
                                                + currentStatus + " to " + newStatus
                                ));
                    }

                    if ("SHIPPED".equals(newStatus)
                            && (order.getCourierName() == null
                            || order.getCourierName().isBlank()
                            || order.getTrackingNumber() == null
                            || order.getTrackingNumber().isBlank())) {

                        return ResponseEntity.badRequest()
                                .body(Map.of(
                                        "message",
                                        "Add courier name and tracking number before shipping"
                                ));
                    }

                    order.setOrderStatus(newStatus);
                    // Generate tracking token for older orders
                    if (order.getTrackingToken() == null ||
                            order.getTrackingToken().isBlank()) {

                        order.setTrackingToken(
                                java.util.UUID.randomUUID()
                                        .toString()
                                        .replace("-", "")
                        );
                    }
                    orderRepository.save(order);
                    if ("SHIPPED".equals(newStatus)
                            || "OUT_FOR_DELIVERY".equals(newStatus)
                            || "DELIVERED".equals(newStatus)) {

                        try {
                            smsService.sendOrderNotification(
                                    order.getPhone(),
                                    String.valueOf(order.getId()),
                                    newStatus,
                                    order.getCourierName() == null ? "" : order.getCourierName(),
                                    order.getTrackingNumber() == null ? "" : order.getTrackingNumber(),
                                    publicUrl + "/track/" + order.getTrackingToken()
                            );
                        } catch (Exception e) {
                            log.warn("SMS notification failed; orderId={}, exceptionType={}",
                                    order.getId(), e.getClass().getSimpleName());
                        }
                    }

                    return ResponseEntity.ok(Map.of(
                            "message", "Order status updated successfully",
                            "orderId", order.getId(),
                            "orderStatus", order.getOrderStatus()
                    ));
                })
                .orElseGet(() -> ResponseEntity.notFound().build());
    }


    // Dispatch is the single source of truth for saving the courier URL,
    // moving the order to SHIPPED, and queuing the matching WhatsApp notification.
    @PutMapping("/{id}/delivery")
    @Transactional
    public ResponseEntity<?> updateDeliveryDetails(
            @PathVariable Long id,
            @Valid @RequestBody DispatchOrderRequest request) {
        return orderRepository.findByIdForUpdate(id)
                .map(order -> {
                    if (!"PAID".equalsIgnoreCase(order.getPaymentStatus())) {
                        return ResponseEntity.badRequest().body(Map.of("message", "Payment must be verified before dispatch."));
                    }
                    if ("PENDING".equalsIgnoreCase(order.getRefundStatus())) {
                        return ResponseEntity.status(409).body(Map.of("message", "Dispatch is blocked while a provider refund is pending."));
                    }
                    if (!Set.of("CONFIRMED", "SHIPPED").contains(order.getOrderStatus())) {
                        return ResponseEntity.status(409).body(Map.of("message", "Only confirmed or already shipped orders can be dispatched."));
                    }
                    if (Set.of("CANCELLED", "DELIVERED").contains(order.getOrderStatus())) {
                        return ResponseEntity.badRequest().body(Map.of("message", "This order can no longer be dispatched or have its tracking URL changed."));
                    }
                    String newUrl;
                    try {
                        newUrl = OnlineOrderWhatsAppService.validateTrackingUrlForController(request.trackingUrl());
                    } catch (IllegalArgumentException invalid) {
                        return ResponseEntity.badRequest().body(Map.of("message", invalid.getMessage()));
                    }
                    String previousUrl = order.getTrackingNumber();
                    boolean changed = previousUrl == null || !previousUrl.equals(newUrl);
                    if (changed && previousUrl != null && !previousUrl.isBlank() && !request.confirmTrackingUrlChange()) {
                        return ResponseEntity.status(409).body(Map.of(
                                "message", "A tracking URL is already saved. Confirm explicitly to send an updated tracking message.",
                                "requiresConfirmation", true
                        ));
                    }
                    if (changed) {
                        order.setCourierName("Courier");
                        order.setTrackingNumber(newUrl);
                        order.setShippedAt(java.time.LocalDateTime.now());
                        order.setOrderStatus("SHIPPED");
                        orderRepository.save(order);
                        if (onlineOrderWhatsAppService == null) {
                            return ResponseEntity.status(503).body(Map.of("message", "Online order WhatsApp service is unavailable."));
                        }
                        onlineOrderWhatsAppService.enqueueDispatch(id, newUrl);
                    }
                    return ResponseEntity.ok(Map.of(
                            "message", changed ? "Order dispatched. WhatsApp notification queued." : "This tracking URL is already saved; no duplicate message was queued.",
                            "orderId", id,
                            "courierName", "Courier",
                            "trackingUrl", newUrl,
                            "orderStatus", order.getOrderStatus(),
                            "whatsapp", onlineOrderWhatsAppService == null ? Map.of() : onlineOrderWhatsAppService.status(id)
                    ));
                }).orElseGet(() -> ResponseEntity.notFound().build());
    }

    @GetMapping("/{id}/whatsapp")
    @Transactional(readOnly = true)
    public ResponseEntity<?> getOrderWhatsAppStatus(@PathVariable Long id) {
        if (!orderRepository.existsById(id)) return ResponseEntity.notFound().build();
        if (onlineOrderWhatsAppService == null) return ResponseEntity.status(503).body(Map.of("message", "WhatsApp status is unavailable."));
        return ResponseEntity.ok(onlineOrderWhatsAppService.status(id));
    }

    private Map<String, Object> parsePrescription(String json) {
        return PrescriptionResponseSanitizer.fromJson(json);
    }

    // Convert entity into response DTO
    private String normalizeIndianMobile(String phone) {
        String value = phone == null ? "" : phone.trim();
        if (value.isEmpty() || !value.matches("[+0-9()\\s-]+")) {
            throw new IllegalArgumentException("Enter a valid 10-digit Indian mobile number, optionally with the +91 country code.");
        }
        String digits = value.replaceAll("[^0-9]", "");
        if (digits.length() == 10 && digits.matches("[6-9][0-9]{9}")) return digits;
        if (digits.length() == 12 && digits.startsWith("91") && digits.substring(2).matches("[6-9][0-9]{9}")) return digits.substring(2);
        throw new IllegalArgumentException("Enter a valid 10-digit Indian mobile number, optionally with the +91 country code.");
    }

    private String normalizeCustomerPhone(String phone) {
        if (phone == null || phone.isBlank()) return null;
        try {
            return normalizeIndianMobile(phone);
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    private AdminOrderResponse convertToResponse(Order order) {

        List<AdminOrderItemResponse> items = order.getItems()
                .stream()
                .map(item -> new AdminOrderItemResponse(
                        item.getId(),
                        item.getProductId(),
                        item.getProductName(),
                        item.getQuantity(),
                        item.getPrice(),
                        item.getPrescriptionType(),
                        item.getLensType(),
                        item.getPhotochromic(),
                        parsePrescription(item.getPrescriptionJson())
                ))
                .toList();

        return new AdminOrderResponse(
                order.getId(),
                order.getCustomerId(),
                order.getCustomerName(),
                order.getEmail(),
                normalizeCustomerPhone(order.getPhone()),
                order.getAddress(),
                order.getCity(),
                order.getState(),
                order.getPincode(),
                order.getTotalAmount(),
                order.getPaymentStatus(),
                order.getRefundStatus(),
                order.getPaymentCreationStatus(),
                order.getOrderStatus(),
                order.isStockReserved(),
                order.getRazorpayOrderId(),
                order.getRazorpayPaymentId(),
                order.getCourierName(),
                order.getTrackingNumber(),
                order.getShippedAt(),
                order.getTrackingToken(),
                order.getOrderDate(),
                order.isWhatsappOptIn(),
                items
        );
    }
}
