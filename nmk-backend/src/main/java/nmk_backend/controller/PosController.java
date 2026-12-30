package nmk_backend.controller;

import nmk_backend.dto.PosCheckoutRequest;
import nmk_backend.dto.PosSaleResponse;
import nmk_backend.dto.PosCatalogResponse;
import nmk_backend.dto.PosLocationResponse;
import nmk_backend.dto.PosCustomerOrderHistoryResponse;
import nmk_backend.entity.Order;
import nmk_backend.repository.OrderRepository;
import nmk_backend.service.PosCatalogService;
import nmk_backend.service.PosCheckoutService;
import nmk_backend.service.AdminLocationAccessService;
import nmk_backend.service.CustomerAccountService;
import nmk_backend.service.WhatsAppBillService;
import jakarta.validation.Valid;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.http.MediaType;
import org.springframework.web.multipart.MultipartFile;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.stream.Collectors;
import org.springframework.data.domain.Sort;

import java.util.Map;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeParseException;

@RestController
@RequestMapping("/api/admin/pos")
public class PosController {

    private static final Logger log = LoggerFactory.getLogger(PosController.class);

    private final PosCheckoutService checkoutService;
    private final PosCatalogService catalogService;
    private final OrderRepository orderRepository;
    private final AdminLocationAccessService locationAccessService;
    private final CustomerAccountService customerAccountService;

    @Autowired(required = false)
    private WhatsAppBillService whatsAppBillService;

    @Autowired
    public PosController(
            PosCheckoutService checkoutService,
            PosCatalogService catalogService,
            OrderRepository orderRepository,
            AdminLocationAccessService locationAccessService,
            CustomerAccountService customerAccountService
    ) {
        this.checkoutService = checkoutService;
        this.catalogService = catalogService;
        this.orderRepository = orderRepository;
        this.locationAccessService = locationAccessService;
        this.customerAccountService = customerAccountService;
    }

    public PosController(
            PosCheckoutService checkoutService,
            PosCatalogService catalogService,
            OrderRepository orderRepository,
            AdminLocationAccessService locationAccessService
    ) {
        this(checkoutService, catalogService, orderRepository, locationAccessService, null);
    }

    @GetMapping("/locations")
    public ResponseEntity<?> getLocations(Authentication authentication) {
        return ResponseEntity.ok(catalogService.getActiveLocations(authentication.getName(), authenticatedRole(authentication)));
    }

    @GetMapping("/catalog")
    public ResponseEntity<?> getCatalog(@RequestParam Long locationId, Authentication authentication) {
        if (locationId == null || locationId <= 0) {
            return ResponseEntity.badRequest().body(Map.of(
                    "message", "A positive locationId is required"
            ));
        }
        try {
            return ResponseEntity.ok(catalogService.getCatalog(locationId, authentication.getName(), authenticatedRole(authentication)));
        } catch (IllegalArgumentException exception) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(Map.of("message", exception.getMessage()));
        }
    }

    @GetMapping("/sales")
    public ResponseEntity<?> getSales(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(required = false) Long locationId,
            @RequestParam(required = false) String fromDate,
            @RequestParam(required = false) String toDate,
            Authentication authentication
    ) {
        if (page < 0 || size < 1 || size > 100
                || (locationId != null && locationId <= 0)) {
            return ResponseEntity.badRequest().body(Map.of(
                    "message", "Page must be non-negative, size must be 1-100, and locationId must be positive"
            ));
        }
        LocalDate from;
        LocalDate to;
        try {
            from = fromDate == null || fromDate.isBlank() ? null : LocalDate.parse(fromDate.trim());
            to = toDate == null || toDate.isBlank() ? null : LocalDate.parse(toDate.trim());
        } catch (DateTimeParseException exception) {
            return ResponseEntity.badRequest().body(Map.of("message", "Dates must use YYYY-MM-DD format."));
        }
        if (from != null && to != null && from.isAfter(to)) {
            return ResponseEntity.badRequest().body(Map.of("message", "From date must be on or before to date."));
        }
        LocalDateTime fromStart = from == null ? null : from.atStartOfDay();
        LocalDateTime toExclusive = to == null ? null : to.plusDays(1).atStartOfDay();
        PageRequest pageable = PageRequest.of(page, size, Sort.by(Sort.Direction.DESC, "createdAt")
                .and(Sort.by(Sort.Direction.DESC, "id")));
        Page<PosSaleResponse> result = checkoutService.getSales(
                locationId, fromStart, toExclusive, pageable, authentication.getName(), authenticatedRole(authentication));
        return ResponseEntity.ok(result);
    }

    @GetMapping("/customers")
    public ResponseEntity<?> getCustomers(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "50") int size,
            @RequestParam(defaultValue = "ALL") String period,
            Authentication authentication
    ) {
        if (page < 0 || size < 1 || size > 100) {
            return ResponseEntity.badRequest().body(Map.of(
                    "message", "Page must be non-negative and size must be between 1 and 100."
            ));
        }
        String normalizedPeriod = period == null ? "ALL" : period.trim().toUpperCase(java.util.Locale.ROOT);
        if (!java.util.Set.of("ALL", "WEEK", "MONTH", "6MONTHS", "YEAR").contains(normalizedPeriod)) {
            return ResponseEntity.badRequest().body(Map.of(
                    "message", "Period must be ALL, WEEK, MONTH, 6MONTHS or YEAR."
            ));
        }
        if (customerAccountService == null) {
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(Map.of(
                    "message", "Customer directory is unavailable."
            ));
        }
        String role = authenticatedRole(authentication);
        var pageable = PageRequest.of(page, size);
        if ("ADMIN".equalsIgnoreCase(role)) {
            return ResponseEntity.ok(customerAccountService.getCustomers(pageable, null, normalizedPeriod));
        }
        List<Long> allowedLocations = locationAccessService.getAccessibleLocationIds(
                authentication.getName(), role
        );
        return ResponseEntity.ok(customerAccountService.getCustomers(pageable, allowedLocations, normalizedPeriod));
    }

    @GetMapping("/customers/directory")
    public ResponseEntity<?> getCustomerDirectory(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "100") int size
    ) {
        if (page < 0 || size < 1 || size > 100) {
            return ResponseEntity.badRequest().body(Map.of(
                    "message", "Page must be non-negative and size must be between 1 and 100."
            ));
        }
        if (customerAccountService == null) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(Map.of(
                    "message", "Customer directory is unavailable."
            ));
        }
        return ResponseEntity.ok(customerAccountService.getCustomerDirectory(
                PageRequest.of(page, size, Sort.by(Sort.Direction.ASC, "name").and(Sort.by(Sort.Direction.ASC, "id")))
        ));
    }

    @GetMapping("/customers/profile")
    public ResponseEntity<?> getCustomerProfile(@RequestParam String phone) {
        if (customerAccountService == null) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(Map.of("message", "Customer profiles are unavailable."));
        }
        try {
            return ResponseEntity.ok(customerAccountService.getCustomerProfile(phone));
        } catch (IllegalArgumentException ex) {
            return ResponseEntity.badRequest().body(Map.of("message", ex.getMessage()));
        }
    }

    @PutMapping("/customers/profile")
    public ResponseEntity<?> saveCustomerProfile(
            @RequestParam String phone,
            @RequestBody Map<String, Object> request
    ) {
        if (customerAccountService == null) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(Map.of("message", "Customer profiles are unavailable."));
        }
        try {
            return ResponseEntity.ok(customerAccountService.saveCustomerProfile(phone, request));
        } catch (IllegalArgumentException ex) {
            return ResponseEntity.badRequest().body(Map.of("message", ex.getMessage()));
        }
    }

    @GetMapping("/customers/wallet")
    public ResponseEntity<?> getCustomerWallet(@RequestParam String phone) {
        try {
            return ResponseEntity.ok(customerAccountService.getWalletBalance(phone));
        } catch (IllegalArgumentException ex) {
            return ResponseEntity.badRequest().body(Map.of("message", ex.getMessage()));
        }
    }

    @GetMapping("/customers/history")
    public ResponseEntity<?> getCustomerHistory(
            @RequestParam String phone,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "50") int size,
            Authentication authentication
    ) {
        if (page < 0 || size < 1 || size > 100
                || phone == null || phone.replaceAll("[^0-9]", "").length() < 10
                || phone.replaceAll("[^0-9]", "").length() > 15) {
            return ResponseEntity.badRequest().body(Map.of(
                    "message", "Enter a valid customer phone number and use page >= 0 with size between 1 and 100."
            ));
        }
        PageRequest pageable = PageRequest.of(page, size);
        return ResponseEntity.ok(checkoutService.getCustomerSales(
                phone, pageable, authentication.getName(), authenticatedRole(authentication)
        ));
    }

    @GetMapping("/customers/online-history")
    @Transactional(readOnly = true)
    public ResponseEntity<?> getOnlineCustomerHistory(
            @RequestParam String phone,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "50") int size,
            Authentication authentication
    ) {
        String digits = phone == null ? "" : phone.replaceAll("[^0-9]", "");
        if (page < 0 || size < 1 || size > 100 || digits.length() < 10 || digits.length() > 15) {
            return ResponseEntity.badRequest().body(Map.of("message", "Enter a valid customer phone number."));
        }
        if (orderRepository == null) {
            throw new IllegalStateException("Online customer history is unavailable.");
        }
        PageRequest pageable = PageRequest.of(page, size);
        String role = authenticatedRole(authentication);
        String lastTen = digits.substring(digits.length() - 10);
        Page<Long> idPage;
        if ("ADMIN".equalsIgnoreCase(role)) {
            idPage = orderRepository.findCustomerOrderIdsByPhoneLastTen(lastTen, pageable);
        } else {
            List<Long> allowedLocations = locationAccessService.getAccessibleLocationIds(
                    authentication.getName(), role
            );
            idPage = allowedLocations.isEmpty() ? Page.empty(pageable)
                    : orderRepository.findCustomerOrderIdsByPhoneLastTenAndLocationIdIn(
                            lastTen, allowedLocations, pageable
                    );
        }
        if (idPage.isEmpty()) {
            return ResponseEntity.ok(new PageImpl<>(
                    List.of(), pageable, idPage.getTotalElements()
            ));
        }
        Map<Long, Order> ordersById = orderRepository.findWithItemsByIdIn(idPage.getContent())
                .stream()
                .collect(Collectors.toMap(Order::getId, order -> order));
        List<PosCustomerOrderHistoryResponse> content = idPage.getContent().stream()
                .map(ordersById::get)
                .filter(java.util.Objects::nonNull)
                .map(PosCustomerOrderHistoryResponse::from)
                .toList();
        return ResponseEntity.ok(new PageImpl<>(content, pageable, idPage.getTotalElements()));
    }

    @GetMapping("/sales/{saleId}/items/{itemId}/prescription")
    public ResponseEntity<?> getSaleItemPrescription(
            @PathVariable Long saleId,
            @PathVariable Long itemId,
            Authentication authentication
    ) {
        if (saleId == null || saleId <= 0 || itemId == null || itemId <= 0) {
            return ResponseEntity.badRequest().build();
        }
        return ResponseEntity.ok(checkoutService.getPrescriptionAccess(
                saleId, itemId, authentication.getName(), authenticatedRole(authentication)
        ));
    }

    @GetMapping("/sales/{saleId}")
    public ResponseEntity<?> getSale(@PathVariable Long saleId, Authentication authentication) {
        if (saleId <= 0) {
            return ResponseEntity.badRequest().build();
        }
        return ResponseEntity.ok(checkoutService.getSale(saleId, authentication.getName(), authenticatedRole(authentication)));
    }

    @GetMapping("/checkout/reconcile")
    public ResponseEntity<?> reconcileCheckout(
            @RequestParam String idempotencyKey,
            Authentication authentication
    ) {
        if (authentication == null || authentication.getName() == null
                || authentication.getName().isBlank()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(Map.of("message", "Staff authentication is required."));
        }
        try {
            PosSaleResponse sale = checkoutService.reconcileCheckout(
                    idempotencyKey, authentication.getName(), authenticatedRole(authentication));
            if (sale == null) {
                return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of(
                        "status", "NOT_RECORDED",
                        "message", "No sale has been recorded for this checkout key. You may retry the exact same checkout."
                ));
            }
            return ResponseEntity.ok(Map.of("status", "COMPLETED", "sale", sale));
        } catch (IllegalArgumentException exception) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(Map.of(
                    "message", exception.getMessage() == null ? "Checkout status is unavailable." : exception.getMessage()
            ));
        }
    }

    @PostMapping("/checkout")
    public ResponseEntity<?> checkout(
            @Valid @RequestBody PosCheckoutRequest request,
            Authentication authentication
    ) {
        if (authentication == null || authentication.getName() == null
                || authentication.getName().isBlank()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(Map.of("message", "Staff authentication is required"));
        }

        try {
            PosSaleResponse response = checkoutService.checkout(
                    request,
                    authentication.getName(),
                    authenticatedRole(authentication)
            );
            return ResponseEntity.status(HttpStatus.CREATED).body(response);
        } catch (DataIntegrityViolationException exception) {
            Throwable rootCause = exception.getMostSpecificCause();
            log.error(
                    "POS checkout database integrity failure. locationId={}, shiftId={}, idempotencyKey={}, rootCauseType={}",
                    request.getLocationId(),
                    request.getShiftId(),
                    request.getIdempotencyKey(),
                    rootCause == null ? "unknown" : rootCause.getClass().getSimpleName(),
                    exception
            );
            return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of(
                    "message",
                    "Checkout was rejected by a database integrity constraint and the transaction was rolled back. Keep this idempotency key; do not retry with a new key until the database error has been checked."
            ));
        } catch (IllegalArgumentException exception) {
            return ResponseEntity.badRequest().body(Map.of(
                    "message",
                    exception.getMessage() == null ? "Invalid checkout request" : exception.getMessage()
            ));
        }
    }


    @PutMapping("/customers/whatsapp-consent")
    public ResponseEntity<?> updateWhatsAppConsent(@RequestBody Map<String, Object> request) {
        if (whatsAppBillService == null) return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(Map.of("message", "WhatsApp service is unavailable."));
        Object rawPhone = request.get("phone");
        Object rawConsent = request.get("optedIn");
        if (!(rawConsent instanceof Boolean optedIn)) return ResponseEntity.badRequest().body(Map.of("message", "optedIn must be true or false."));
        try {
            return ResponseEntity.ok(whatsAppBillService.saveConsent(
                    rawPhone == null ? null : String.valueOf(rawPhone),
                    optedIn,
                    request.get("source") == null ? "IN_STORE" : String.valueOf(request.get("source")),
                    request.get("saleId") instanceof Number ? ((Number) request.get("saleId")).longValue() : null
            ));
        } catch (IllegalArgumentException ex) {
            return ResponseEntity.badRequest().body(Map.of("message", ex.getMessage()));
        }
    }

    @PostMapping(value = "/sales/{saleId}/whatsapp-invoice-image", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<?> attachWhatsAppInvoiceImage(
            @PathVariable Long saleId,
            @RequestPart("file") MultipartFile file,
            Authentication authentication
    ) {
        if (saleId == null || saleId <= 0 || file == null || file.isEmpty()) {
            return ResponseEntity.badRequest().body(Map.of("message", "A valid sale ID and invoice image are required."));
        }
        if (file.getSize() > 5L * 1024 * 1024) {
            return ResponseEntity.status(HttpStatus.PAYLOAD_TOO_LARGE)
                    .body(Map.of("message", "Invoice image must not exceed 5 MB."));
        }
        if (!MediaType.IMAGE_PNG_VALUE.equalsIgnoreCase(file.getContentType())) {
            return ResponseEntity.status(HttpStatus.UNSUPPORTED_MEDIA_TYPE)
                    .body(Map.of("message", "Only PNG invoice images are accepted."));
        }
        if (authentication == null || authentication.getName() == null || authentication.getName().isBlank()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(Map.of("message", "Staff authentication is required."));
        }
        if (whatsAppBillService == null) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(Map.of("message", "WhatsApp service is unavailable."));
        }
        // Do not let an authenticated cashier attach an arbitrary image to a sale
        // belonging to a store/location they are not authorized to access.
        try {
            checkoutService.getSale(saleId, authentication.getName(), authenticatedRole(authentication));
        } catch (IllegalArgumentException ex) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(Map.of("message", ex.getMessage()));
        }
        try {
            boolean queued = whatsAppBillService.attachInvoiceImage(saleId, file.getBytes(), file.getContentType());
            return ResponseEntity.accepted().body(Map.of("saleId", saleId, "queued", queued,
                    "status", queued ? "PENDING" : "NOT_QUEUED"));
        } catch (IllegalArgumentException ex) {
            return ResponseEntity.badRequest().body(Map.of("message", ex.getMessage()));
        } catch (java.io.IOException ex) {
            return ResponseEntity.badRequest().body(Map.of("message", "Invoice image could not be read."));
        }
    }

    @GetMapping("/sales/{saleId}/whatsapp-status")
    public ResponseEntity<?> getWhatsAppBillStatus(
            @PathVariable Long saleId,
            Authentication authentication
    ) {
        if (saleId == null || saleId <= 0) return ResponseEntity.badRequest().build();
        if (whatsAppBillService == null) return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(Map.of("message", "WhatsApp service is unavailable."));
        try {
            checkoutService.getSale(saleId, authentication.getName(), authenticatedRole(authentication));
            return ResponseEntity.ok(whatsAppBillService.getStatus(saleId));
        } catch (IllegalArgumentException ex) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(Map.of("message", ex.getMessage()));
        }
    }

    @PostMapping("/sales/{saleId}/whatsapp-retry")
    public ResponseEntity<?> retryWhatsAppBill(
            @PathVariable Long saleId,
            @RequestBody(required = false) Map<String, Object> request,
            Authentication authentication
    ) {
        if (saleId == null || saleId <= 0) return ResponseEntity.badRequest().build();
        if (whatsAppBillService == null) return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(Map.of("message", "WhatsApp service is unavailable."));
        PosSaleResponse sale;
        try {
            sale = checkoutService.getSale(saleId, authentication.getName(), authenticatedRole(authentication));
        } catch (IllegalArgumentException ex) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(Map.of("message", ex.getMessage()));
        }
        try {
            boolean customerRequestedThisInvoice = request != null
                    && Boolean.TRUE.equals(request.get("customerRequestedThisInvoice"));
            if (!customerRequestedThisInvoice) {
                return ResponseEntity.badRequest().body(Map.of(
                        "message", "Confirm that the customer specifically requested this invoice before resending."
                ));
            }
            String status = whatsAppBillService.prepareResend(saleId, sale.getCustomerPhone());
            return ResponseEntity.accepted().body(Map.of("saleId", saleId, "status", status));
        } catch (IllegalArgumentException ex) {
            return ResponseEntity.badRequest().body(Map.of("message", ex.getMessage()));
        }
    }

    private String authenticatedRole(Authentication authentication) {
        return authentication.getAuthorities().stream()
                .map(authority -> authority.getAuthority())
                .filter(authority -> authority.startsWith("ROLE_"))
                .map(authority -> authority.substring(5))
                .findFirst()
                .orElse("CASHIER");
    }
}
