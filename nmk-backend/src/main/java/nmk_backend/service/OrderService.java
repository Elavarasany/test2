
package nmk_backend.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import nmk_backend.dto.CreateOrderRequest;
import nmk_backend.dto.OrderItemRequest;
import nmk_backend.entity.InventoryLocation;
import nmk_backend.entity.Order;
import nmk_backend.entity.OrderItem;
import nmk_backend.entity.Product;
import nmk_backend.entity.ProductVariant;
import nmk_backend.repository.InventoryLocationRepository;
import nmk_backend.repository.OrderRepository;
import nmk_backend.repository.ProductRepository;
import nmk_backend.repository.ProductVariantRepository;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;

@Service
public class OrderService {

    @Autowired
    private ApplicationEventPublisher applicationEventPublisher;


    private static final String VARIANT_INVENTORY = "VARIANT_INVENTORY";
    private static final String LEGACY_PRODUCT = "LEGACY_PRODUCT";
    private static final String ORDER_REFERENCE = "ORDER";

    private static final ObjectMapper PRESCRIPTION_WRITER =
            new ObjectMapper();

    private static final ObjectMapper VARIANT_WRITER =
            new ObjectMapper();

    private static final List<String> EYE_FIELDS =
            List.of("sph", "cyl", "axis", "add");

    private static final List<String> CONTACT_EYE_FIELDS =
            List.of("sph", "cyl", "axis", "boxes");

    private final OrderRepository orderRepository;
    private final ProductRepository productRepository;
    private final ProductVariantRepository variantRepository;
    private final InventoryLocationRepository locationRepository;
    private final InventoryService inventoryService;
    private final String checkoutLocationCode;
    private final PrescriptionImageKitService prescriptionStorage;
    private final CustomerIdentityService customerIdentityService;
    private final CustomerAccountService customerAccountService;

    @Autowired
    public OrderService(
            OrderRepository orderRepository,
            ProductRepository productRepository,
            ProductVariantRepository variantRepository,
            InventoryLocationRepository locationRepository,
            InventoryService inventoryService,
            PrescriptionImageKitService prescriptionStorage,
            CustomerIdentityService customerIdentityService,
            CustomerAccountService customerAccountService,
            @Value("${inventory.checkout.location-code:}") String checkoutLocationCode
    ) {
        this.orderRepository = orderRepository;
        this.productRepository = productRepository;
        this.variantRepository = variantRepository;
        this.locationRepository = locationRepository;
        this.inventoryService = inventoryService;
        this.prescriptionStorage = prescriptionStorage;
        this.customerIdentityService = customerIdentityService;
        this.customerAccountService = customerAccountService;
        this.checkoutLocationCode = checkoutLocationCode;
    }

    // Compatibility constructor for tests that provide prescription and identity
    // services but do not exercise customer-account linking.
    public OrderService(
            OrderRepository orderRepository,
            ProductRepository productRepository,
            ProductVariantRepository variantRepository,
            InventoryLocationRepository locationRepository,
            InventoryService inventoryService,
            PrescriptionImageKitService prescriptionStorage,
            CustomerIdentityService customerIdentityService,
            String checkoutLocationCode
    ) {
        this(
                orderRepository,
                productRepository,
                variantRepository,
                locationRepository,
                inventoryService,
                prescriptionStorage,
                customerIdentityService,
                null,
                checkoutLocationCode
        );
    }

    // Retained for focused legacy unit tests that do not exercise uploaded assets.
    public OrderService(
            OrderRepository orderRepository,
            ProductRepository productRepository,
            ProductVariantRepository variantRepository,
            InventoryLocationRepository locationRepository,
            InventoryService inventoryService,
            String checkoutLocationCode
    ) {
        this(
                orderRepository,
                productRepository,
                variantRepository,
                locationRepository,
                inventoryService,
                null,
                null,
                null,
                checkoutLocationCode
        );
    }

    @Transactional
    public Order createPendingOrder(CreateOrderRequest request) {

        if (request == null
                || request.getItems() == null
                || request.getItems().isEmpty()) {
            throw new IllegalArgumentException("Cart is empty");
        }
        if (request.getCheckoutIdempotencyKey() == null
                || request.getCheckoutIdempotencyKey().isBlank()
                || request.getCheckoutIdempotencyKey().trim().length() > 100) {
            throw new IllegalArgumentException("A valid checkout idempotency key is required.");
        }

        String checkoutKey = request.getCheckoutIdempotencyKey().trim();
        String checkoutFingerprint = checkoutRequestFingerprint(request);
        Order existingCheckout = findExistingCheckout(checkoutKey, checkoutFingerprint, false);
        if (existingCheckout != null) {
            return existingCheckout;
        }

        if (checkoutLocationCode == null
                || checkoutLocationCode.isBlank()) {
            throw new IllegalStateException(
                    "Checkout inventory location is not configured."
            );
        }

        InventoryLocation location = locationRepository
                .findByCode(checkoutLocationCode.trim())
                .orElseThrow(() -> new IllegalStateException(
                        "Configured checkout inventory location was not found."
                ));

        // Lock location first. InventoryService uses the same lock order.
        location = locationRepository.findByIdForUpdate(location.getId())
                .orElseThrow(() -> new IllegalStateException(
                        "Checkout inventory location was not found."
                ));

        if (!location.isActive()) {
            throw new IllegalStateException(
                    "Checkout inventory location is inactive."
            );
        }

        // The location lock serializes concurrent requests using the same checkout key.
        // Recheck after acquiring it so only one request can reserve the cart.
        existingCheckout = findExistingCheckout(checkoutKey, checkoutFingerprint, true);
        if (existingCheckout != null) {
            return existingCheckout;
        }

        /*
         * Resolve all requested variant parent IDs first.
         * Lock products and variants in deterministic order to reduce
         * deadlock risk when a cart contains multiple variants.
         */
        Map<Long, Long> variantProductIds = new TreeMap<>();

        for (OrderItemRequest itemRequest : request.getItems()) {

            validateCartItem(itemRequest);

            Long variantId = itemRequest.getVariantId();

            Long parentProductId = variantRepository
                    .findProductIdByVariantId(variantId)
                    .orElseThrow(() -> new IllegalArgumentException(
                            "Product variant not found."
                    ));

            if (!parentProductId.equals(itemRequest.getProductId())) {
                throw new IllegalArgumentException(
                        "Selected variant does not belong to the requested product."
                );
            }

            variantProductIds.put(variantId, parentProductId);
        }

        // Lock parent products in ascending ID order.
        Map<Long, Product> lockedProducts = new TreeMap<>();

        variantProductIds.values().stream()
                .distinct()
                .sorted()
                .forEach(productId -> {
                    Product product = productRepository
                            .findByIdForUpdate(productId)
                            .orElseThrow(() ->
                                    new IllegalArgumentException(
                                            "Product not found."
                                    )
                            );

                    if (!product.isActive()
                            || product.getArchivedAt() != null
                            || !Boolean.TRUE.equals(product.getWebsiteVisible())) {
                        throw new IllegalArgumentException(
                                product.getName() + " is unavailable on the website."
                        );
                    }

                    lockedProducts.put(productId, product);
                });

        // Lock variants in ascending variant ID order.
        Map<Long, ProductVariant> lockedVariants = new TreeMap<>();

        for (Map.Entry<Long, Long> entry : variantProductIds.entrySet()) {

            ProductVariant variant = variantRepository
                    .findByIdForUpdate(entry.getKey())
                    .orElseThrow(() ->
                            new IllegalArgumentException(
                                    "Product variant not found."
                            )
                    );

            if (!variant.isActive()) {
                throw new IllegalArgumentException(
                        "Selected product variant is unavailable."
                );
            }

            if (variant.getProduct() == null
                    || !entry.getValue().equals(
                    variant.getProduct().getId()
            )) {
                throw new IllegalArgumentException(
                        "Product variant relationship is invalid."
                );
            }

            lockedVariants.put(entry.getKey(), variant);
        }

        Order order = new Order();

        order.setCustomerName(request.getCustomerName());
        order.setEmail(request.getEmail());
        order.setPhone(request.getPhone());
        order.setWhatsappOptIn(request.isWhatsappOptIn());

        if (customerIdentityService != null) {
            order.setCustomerId(
                    customerIdentityService.getOrCreateCustomerId(request.getPhone()));
        }

        if (customerAccountService != null) {
            order.setCustomer(customerAccountService.findOrCreate(
                    request.getCustomerName(), request.getEmail(), request.getPhone()));
        }
        order.setAddress(request.getAddress());
        order.setCity(request.getCity());
        order.setState(request.getState());
        order.setPincode(request.getPincode());
        order.setPaymentStatus("PENDING");
        order.setCheckoutIdempotencyKey(checkoutKey);
        order.setCheckoutRequestFingerprint(checkoutFingerprint);
        order.setReservationType(VARIANT_INVENTORY);
        order.setInventoryLocationId(location.getId());

        BigDecimal total = BigDecimal.ZERO;

        List<OrderItem> orderItems = new ArrayList<>();

        // Aggregate requested stock by variant ID.
        Map<Long, Integer> reservedQuantities = new TreeMap<>();

        for (OrderItemRequest itemRequest : request.getItems()) {

            ProductVariant variant = lockedVariants.get(
                    itemRequest.getVariantId()
            );

            Product product = lockedProducts.get(
                    variantProductIds.get(itemRequest.getVariantId())
            );

            if (variant == null || product == null) {
                throw new IllegalStateException(
                        "Unable to resolve selected product variant."
                );
            }

            reservedQuantities.merge(
                    variant.getId(),
                    itemRequest.getQuantity(),
                    (current, added) -> {
                        try {
                            return Math.addExact(current, added);
                        } catch (ArithmeticException exception) {
                            throw new IllegalArgumentException(
                                    "Requested quantity is too large."
                            );
                        }
                    }
            );

            BigDecimal basePrice = variant.getSellingPriceOverride() != null
                    ? variant.getSellingPriceOverride()
                    : product.getPrice();

            if (basePrice == null || basePrice.signum() < 0) {
                throw new IllegalStateException(
                        "Product price is invalid."
                );
            }

            BigDecimal unitPrice = basePrice;

            boolean isEyeglasses =
                    "Eyeglasses".equalsIgnoreCase(product.getCategory());

            String prescription = itemRequest.getPrescriptionType();
            String lens = itemRequest.getLensType();

            boolean photochromic = Boolean.TRUE.equals(
                    itemRequest.getPhotochromic()
            );

            if (isEyeglasses) {
                validateEyeglassPrescription(itemRequest);

                if (prescription == null || prescription.isBlank()) {
                    throw new IllegalArgumentException(
                            "Please select a Power Type for Eyeglasses."
                    );
                }

                BigDecimal lensPrice = BigDecimal.ZERO;

                switch (prescription) {

                    case "Frame Only":
                        lensPrice = BigDecimal.ZERO;
                        break;

                    case "Single Vision":
                    case "Progressive":
                    case "Bifocal":

                        if (lens == null || lens.isBlank()) {
                            throw new IllegalArgumentException(
                                    "Please select a lens type."
                            );
                        }

                        switch (prescription) {

                            case "Single Vision":
                                switch (lens) {
                                    case "ClearGuard":
                                        lensPrice = BigDecimal.valueOf(899);
                                        break;
                                    case "ClearGuard Blue":
                                        lensPrice = BigDecimal.valueOf(1649);
                                        break;
                                    case "ClearGuard Plus":
                                        lensPrice = BigDecimal.valueOf(1989);
                                        break;
                                    case "ClearGuard NightDrive":
                                        lensPrice = BigDecimal.valueOf(2899);
                                        break;
                                    default:
                                        throw new IllegalArgumentException(
                                                "Invalid lens type."
                                        );
                                }

                                if (photochromic) {
                                    lensPrice = lensPrice.add(
                                            BigDecimal.valueOf(689)
                                    );
                                }
                                break;

                            case "Progressive":
                                switch (lens) {
                                    case "ClearGuard":
                                        lensPrice = BigDecimal.valueOf(1799);
                                        break;
                                    case "ClearGuard Blue":
                                        lensPrice = BigDecimal.valueOf(2449);
                                        break;
                                    case "ClearGuard Plus":
                                        lensPrice = BigDecimal.valueOf(2989);
                                        break;
                                    case "ClearGuard NightDrive":
                                        lensPrice = BigDecimal.valueOf(3899);
                                        break;
                                    default:
                                        throw new IllegalArgumentException(
                                                "Invalid lens type."
                                        );
                                }

                                if (photochromic) {
                                    lensPrice = lensPrice.add(
                                            BigDecimal.valueOf(989)
                                    );
                                }
                                break;

                            case "Bifocal":
                                switch (lens) {
                                    case "ClearGuard":
                                        lensPrice = BigDecimal.valueOf(1399);
                                        break;
                                    case "ClearGuard Blue":
                                        lensPrice = BigDecimal.valueOf(1849);
                                        break;
                                    case "ClearGuard Plus":
                                        lensPrice = BigDecimal.valueOf(2489);
                                        break;
                                    case "ClearGuard NightDrive":
                                        lensPrice = BigDecimal.valueOf(2999);
                                        break;
                                    default:
                                        throw new IllegalArgumentException(
                                                "Invalid lens type."
                                        );
                                }

                                if (photochromic) {
                                    lensPrice = lensPrice.add(
                                            BigDecimal.valueOf(989)
                                    );
                                }
                                break;
                        }
                        break;

                    default:
                        throw new IllegalArgumentException(
                                "Invalid Power Type."
                        );
                }

                unitPrice = unitPrice.add(lensPrice);

            } else if ("Contact Lenses".equalsIgnoreCase(product.getCategory())) {
                validateContactLensPrescription(itemRequest);
            } else if (
                    prescription != null
                            || lens != null
                            || photochromic
                            || (itemRequest.getLensKind() != null && !itemRequest.getLensKind().isBlank())
                            || (itemRequest.getPrescription() != null && !itemRequest.getPrescription().isEmpty())
                            || (itemRequest.getPrescriptionFileName() != null && !itemRequest.getPrescriptionFileName().isBlank())
            ) {
                throw new IllegalArgumentException(
                        "Lens customization is only available for Eyeglasses and Contact Lenses."
                );
            }

            BigDecimal itemTotal = unitPrice.multiply(
                    BigDecimal.valueOf(itemRequest.getQuantity())
            );

            total = total.add(itemTotal);

            OrderItem orderItem = new OrderItem();

            orderItem.setProductId(product.getId());
            orderItem.setProductName(product.getName());
            orderItem.setQuantity(itemRequest.getQuantity());
            orderItem.setPrice(unitPrice);

            // Store the selected variant snapshot.
            orderItem.setVariantId(variant.getId());
            orderItem.setVariantSku(variant.getSku());
            orderItem.setVariantName(variant.getVariantName());

            try {
                String attributesJson = VARIANT_WRITER.writeValueAsString(
                        variant.getAttributes()
                );

                if (attributesJson.length() > 4000) {
                    throw new IllegalArgumentException(
                            "Variant attributes are too large to save."
                    );
                }

                orderItem.setVariantAttributesJson(attributesJson);

            } catch (JsonProcessingException exception) {
                throw new IllegalStateException(
                        "Unable to save selected variant details.",
                        exception
                );
            }

            if (isEyeglasses) {

                orderItem.setPrescriptionType(prescription);

                if ("Frame Only".equals(prescription)) {
                    orderItem.setLensType(null);
                    orderItem.setPhotochromic(false);
                } else {
                    orderItem.setLensType(lens);
                    orderItem.setPhotochromic(photochromic);
                }
            }

            orderItem.setPrescriptionJson(
                    toPrescriptionJson(
                            itemRequest.getPrescription(),
                            itemRequest.getPrescriptionFileName(),
                            itemRequest.getLensKind()
                    )
            );

            orderItem.setOrder(order);
            orderItems.add(orderItem);
        }

        order.setTotalAmount(total);
        order.setItems(orderItems);

        order.setStockReserved(true);
        order.setReservationExpiresAt(
                LocalDateTime.now().plusMinutes(15)
        );

        /*
         * Flush the order first to obtain its database ID.
         * Inventory movements use this ID as their audit reference.
         */
        Order savedOrder = orderRepository.saveAndFlush(order);

        // Reserve variant stock in deterministic order.
        for (Map.Entry<Long, Integer> entry :
                reservedQuantities.entrySet()) {

            Long variantId = entry.getKey();
            int quantity = entry.getValue();

            String idempotencyKey =
                    "ORDER-" + savedOrder.getId()
                            + "-VARIANT-" + variantId
                            + "-RESERVE";

            inventoryService.reserveStock(
                    location.getId(),
                    variantId,
                    quantity,
                    idempotencyKey,
                    null,
                    "Customer checkout stock reservation",
                    ORDER_REFERENCE,
                    savedOrder.getId()
            );
        }

        if (applicationEventPublisher != null) {
            applicationEventPublisher.publishEvent(new AdminNotificationEvent(
                    AdminNotificationEvent.ORDER,
                    "New website order received",
                    "Order #" + savedOrder.getId() + " from " + savedOrder.getCustomerName(),
                    "/admin/dashboard?section=Orders",
                    String.valueOf(savedOrder.getId())
            ));
        }

        return savedOrder;
    }

    private Order findExistingCheckout(String checkoutKey, String fingerprint, boolean lockForUpdate) {
        Optional<Order> existingOrder = lockForUpdate
                ? orderRepository.findByCheckoutIdempotencyKeyForUpdate(checkoutKey)
                : orderRepository.findByCheckoutIdempotencyKey(checkoutKey);
        return existingOrder
                .map(existing -> {
                    if (existing.getCheckoutRequestFingerprint() == null
                            || !MessageDigest.isEqual(
                                    existing.getCheckoutRequestFingerprint().getBytes(java.nio.charset.StandardCharsets.US_ASCII),
                                    fingerprint.getBytes(java.nio.charset.StandardCharsets.US_ASCII))) {
                        throw new ResponseStatusException(
                                HttpStatus.CONFLICT,
                                "This checkout key belongs to a different cart or customer. Do not start another payment until the previous checkout is resolved."
                        );
                    }
                    return existing;
                })
                .orElse(null);
    }

    static String checkoutRequestFingerprint(CreateOrderRequest request) {
        try {
            byte[] payload = PRESCRIPTION_WRITER.writeValueAsBytes(request);
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(payload);
            return HexFormat.of().formatHex(digest);
        } catch (JsonProcessingException | NoSuchAlgorithmException exception) {
            throw new IllegalStateException("Unable to fingerprint checkout request.", exception);
        }
    }

    private void validateEyeglassPrescription(OrderItemRequest itemRequest) {
        String powerType = itemRequest.getPrescriptionType();
        Map<String, Object> rx = itemRequest.getPrescription();

        if ("Frame Only".equals(powerType)) {
            if ((itemRequest.getLensType() != null && !itemRequest.getLensType().isBlank())
                    || Boolean.TRUE.equals(itemRequest.getPhotochromic())
                    || (rx != null && !rx.isEmpty())
                    || (itemRequest.getPrescriptionFileName() != null
                        && !itemRequest.getPrescriptionFileName().isBlank())) {
                throw new IllegalArgumentException(
                        "Frame Only orders cannot include lens or prescription details."
                );
            }
            return;
        }

        if (rx == null || rx.isEmpty()) {
            throw new IllegalArgumentException(
                    "A prescription is required for powered eyeglasses."
            );
        }
        if (!Boolean.TRUE.equals(rx.get("consent"))) {
            throw new IllegalArgumentException(
                    "Please confirm that the prescription details are correct."
            );
        }

        String mode = text(rx.get("mode"));
        if ("image".equalsIgnoreCase(mode)) {
            return; // toPrescriptionJson verifies the private uploaded asset.
        }
        if (!"manual".equalsIgnoreCase(mode)) {
            throw new IllegalArgumentException("Choose a valid prescription input method.");
        }

        boolean hasCylinder = Boolean.TRUE.equals(rx.get("hasCylinder"));
        boolean needsAddition = "Progressive".equals(powerType) || "Bifocal".equals(powerType);
        validateManualPrescriptionEye(rx.get("right"), "right", hasCylinder, needsAddition);
        validateManualPrescriptionEye(rx.get("left"), "left", hasCylinder, needsAddition);
    }

    private void validateManualPrescriptionEye(
            Object raw,
            String eye,
            boolean hasCylinder,
            boolean needsAddition
    ) {
        if (!(raw instanceof Map<?, ?> row)) {
            throw new IllegalArgumentException("Enter the prescription for the " + eye + " eye.");
        }
        if (!isQuarterStepValue(row.get("sph"), new BigDecimal("-20.00"), new BigDecimal("20.00"))) {
            throw new IllegalArgumentException("Enter a valid SPH power for the " + eye + " eye.");
        }
        if (hasCylinder) {
            if (!isQuarterStepValue(row.get("cyl"), new BigDecimal("-6.00"), BigDecimal.ZERO)) {
                throw new IllegalArgumentException("Enter a valid CYL power for the " + eye + " eye.");
            }
            validateAxis(row.get("axis"), eye);
        }
        if (needsAddition
                && !isQuarterStepValue(row.get("add"), new BigDecimal("0.75"), new BigDecimal("3.50"))) {
            throw new IllegalArgumentException("Enter a valid ADD power for the " + eye + " eye.");
        }
    }

    private void validateContactLensPrescription(OrderItemRequest itemRequest) {
        if (!"contact".equalsIgnoreCase(itemRequest.getLensKind())
                || itemRequest.getPrescriptionType() != null
                || itemRequest.getLensType() != null
                || Boolean.TRUE.equals(itemRequest.getPhotochromic())
                || (itemRequest.getPrescriptionFileName() != null
                    && !itemRequest.getPrescriptionFileName().isBlank())) {
            throw new IllegalArgumentException("Contact lenses require contact-lens power details only.");
        }

        Map<String, Object> rx = itemRequest.getPrescription();
        if (rx == null || rx.isEmpty()) {
            throw new IllegalArgumentException("Enter the contact-lens power and box quantity.");
        }

        int totalBoxes = 0;
        for (String eye : List.of("right", "left")) {
            Object raw = rx.get(eye);
            if (raw == null) continue;
            if (!(raw instanceof Map<?, ?> row)) {
                throw new IllegalArgumentException("Contact-lens details for the " + eye + " eye are invalid.");
            }
            if (!isQuarterStepValue(row.get("sph"), new BigDecimal("-20.00"), new BigDecimal("20.00"))) {
                throw new IllegalArgumentException("Select a valid spherical power for the " + eye + " eye.");
            }

            String cylinder = row.get("cyl") == null ? "" : String.valueOf(row.get("cyl")).trim();
            String axis = row.get("axis") == null ? "" : String.valueOf(row.get("axis")).trim();
            if (cylinder.isEmpty() != axis.isEmpty()) {
                throw new IllegalArgumentException("Select both CYL and Axis, or leave both empty, for the " + eye + " eye.");
            }
            if (!cylinder.isEmpty()) {
                if (!isQuarterStepValue(cylinder, new BigDecimal("-6.00"), BigDecimal.ZERO)) {
                    throw new IllegalArgumentException("Select a valid CYL power for the " + eye + " eye.");
                }
                validateAxis(axis, eye);
            }

            try {
                int boxes = new BigDecimal(String.valueOf(row.get("boxes"))).intValueExact();
                if (boxes < 1) throw new ArithmeticException("Boxes must be positive");
                totalBoxes = Math.addExact(totalBoxes, boxes);
            } catch (RuntimeException invalidBoxes) {
                throw new IllegalArgumentException("Select a valid number of boxes for the " + eye + " eye.");
            }
        }

        if (totalBoxes < 1 || totalBoxes != itemRequest.getQuantity()) {
            throw new IllegalArgumentException(
                    "Cart quantity must match the total contact-lens boxes selected for both eyes."
            );
        }
    }

    private boolean isQuarterStepValue(Object raw, BigDecimal minimum, BigDecimal maximum) {
        if (raw == null) return false;
        try {
            BigDecimal value = new BigDecimal(String.valueOf(raw).trim());
            return value.compareTo(minimum) >= 0
                    && value.compareTo(maximum) <= 0
                    && value.multiply(BigDecimal.valueOf(4)).stripTrailingZeros().scale() <= 0;
        } catch (NumberFormatException invalidNumber) {
            return false;
        }
    }

    private void validateAxis(Object raw, String eye) {
        String axis = raw == null ? "" : String.valueOf(raw).trim();
        if (!axis.matches("[0-9]{1,3}")) {
            throw new IllegalArgumentException("Enter an axis between 0 and 180 for the " + eye + " eye.");
        }
        int value = Integer.parseInt(axis);
        if (value < 0 || value > 180) {
            throw new IllegalArgumentException("Enter an axis between 0 and 180 for the " + eye + " eye.");
        }
    }

    private void validateCartItem(OrderItemRequest itemRequest) {

        if (itemRequest == null
                || itemRequest.getProductId() == null
                || itemRequest.getProductId() <= 0
                || itemRequest.getVariantId() == null
                || itemRequest.getVariantId() <= 0
                || itemRequest.getQuantity() == null
                || itemRequest.getQuantity() <= 0) {

            throw new IllegalArgumentException(
                    "Each cart item must contain a valid product, variant and quantity."
            );
        }
    }

    /**
     * Atomically claims a fresh checkout for payment creation.
     * The row lock serializes this transition against reservation expiry.
     */
    @Transactional
    public void markPaymentCreationInProgress(Long orderId) {
        Order order = orderRepository.findByIdForUpdate(orderId)
                .orElseThrow(() -> new IllegalArgumentException("Order not found."));

        if (!order.isStockReserved()
                || !"PENDING".equalsIgnoreCase(order.getPaymentStatus())
                || !"PENDING".equalsIgnoreCase(order.getOrderStatus())) {
            throw new IllegalStateException("This order is no longer eligible for payment creation.");
        }
        if (!"NOT_STARTED".equalsIgnoreCase(order.getPaymentCreationStatus())) {
            throw new IllegalStateException("Payment creation has already started or requires review.");
        }
        if (order.getReservationExpiresAt() == null
                || !order.getReservationExpiresAt().isAfter(LocalDateTime.now())) {
            throw new IllegalStateException("The checkout reservation has expired.");
        }

        order.setPaymentCreationStatus("IN_PROGRESS");
        orderRepository.saveAndFlush(order);
    }

    /**
     * Persists the provider order only while the original stock reservation is
     * still active. This closes the race where Razorpay responds after the
     * 15-minute expiry worker has already released stock.
     */
    @Transactional
    public Order markRazorpayOrderCreated(Long orderId, String razorpayOrderId) {
        if (razorpayOrderId == null || razorpayOrderId.isBlank()) {
            throw new IllegalArgumentException("A valid Razorpay order ID is required.");
        }

        Order order = orderRepository.findByIdForUpdate(orderId)
                .orElseThrow(() -> new IllegalArgumentException("Order not found."));
        LocalDateTime now = LocalDateTime.now();
        if (!order.isStockReserved()
                || !"PENDING".equalsIgnoreCase(order.getPaymentStatus())
                || !"PENDING".equalsIgnoreCase(order.getOrderStatus())
                || !"IN_PROGRESS".equalsIgnoreCase(order.getPaymentCreationStatus())
                || order.getReservationExpiresAt() == null
                || !order.getReservationExpiresAt().isAfter(now)
                || (order.getRazorpayOrderId() != null && !order.getRazorpayOrderId().isBlank())) {
            throw new IllegalStateException(
                    "Checkout reservation expired before Razorpay order creation completed."
            );
        }

        order.setRazorpayOrderId(razorpayOrderId);
        order.setPaymentCreationStatus("CREATED");
        return orderRepository.saveAndFlush(order);
    }

    /**
     * Releases an expired checkout whose Razorpay order-creation request never
     * completed locally. The checkout endpoint must persist the provider ID
     * through markRazorpayOrderCreated before returning it to the browser; this
     * method and that persistence method share the same row lock.
     */
    @Transactional
    public void cancelExpiredInProgressOrder(Long orderId) {
        Order order = orderRepository.findByIdForUpdate(orderId)
                .orElseThrow(() -> new IllegalArgumentException("Order not found."));
        LocalDateTime now = LocalDateTime.now();

        if (!"PENDING".equalsIgnoreCase(order.getOrderStatus())
                || !"PENDING".equalsIgnoreCase(order.getPaymentStatus())
                || !"IN_PROGRESS".equalsIgnoreCase(order.getPaymentCreationStatus())
                || !order.isStockReserved()
                || order.getReservationExpiresAt() == null
                || order.getReservationExpiresAt().isAfter(now)
                || (order.getRazorpayOrderId() != null && !order.getRazorpayOrderId().isBlank())
                || (order.getRazorpayPaymentId() != null && !order.getRazorpayPaymentId().isBlank())) {
            throw new IllegalStateException(
                    "Expired payment creation is no longer eligible for automatic stock release."
            );
        }

        order.setPaymentCreationStatus("FAILED");
        releaseReservationForOrder(order);
    }

    @Transactional
    public void releaseReservation(Long orderId) {

        Order order = orderRepository.findByIdForUpdate(orderId)
                .orElseThrow(() ->
                        new IllegalArgumentException("Order not found.")
                );

        if ("IN_PROGRESS".equalsIgnoreCase(
                order.getPaymentCreationStatus()
        )) {
            throw new IllegalStateException(
                    "Cannot release stock while Razorpay order creation is in progress."
            );
        }

        releaseReservationForOrder(order);
    }

    @Transactional
    public void cancelPendingOrder(Long orderId) {

        Order order = orderRepository.findByIdForUpdate(orderId)
                .orElseThrow(() ->
                        new IllegalArgumentException("Order not found.")
                );

        if (!"PENDING".equalsIgnoreCase(order.getOrderStatus())) {
            throw new IllegalStateException(
                    "Only pending orders can be cancelled through this action."
            );
        }

        if (!"PENDING".equalsIgnoreCase(order.getPaymentStatus())) {
            throw new IllegalStateException(
                    "This order is not an unpaid pending order."
            );
        }

        String creationStatus = order.getPaymentCreationStatus();

        if ("IN_PROGRESS".equalsIgnoreCase(creationStatus)
                || "CREATED".equalsIgnoreCase(creationStatus)) {
            throw new IllegalStateException(
                    "Payment creation has started. Verify payment status before cancelling this order."
            );
        }

        if (order.isStockReserved()) {
            releaseReservationForOrder(order);
        } else {
            order.setPaymentStatus("FAILED");
            order.setOrderStatus("CANCELLED");
            order.setReservationExpiresAt(null);
            orderRepository.save(order);
        }
    }

    /**
     * Called only after the scheduler has checked Razorpay and found no captured,
     * authorized, pending, or otherwise ambiguous payment attempt.
     */
    @Transactional
    public void cancelExpiredCreatedOrder(Long orderId) {
        Order order = orderRepository.findByIdForUpdate(orderId)
                .orElseThrow(() -> new IllegalArgumentException("Order not found."));

        if (!"PENDING".equalsIgnoreCase(order.getOrderStatus())
                || !"PENDING".equalsIgnoreCase(order.getPaymentStatus())
                || !"CREATED".equalsIgnoreCase(order.getPaymentCreationStatus())
                || !order.isStockReserved()
                || order.getReservationExpiresAt() == null
                || order.getReservationExpiresAt().isAfter(LocalDateTime.now())) {
            throw new IllegalStateException("Order is no longer eligible for expired checkout release.");
        }

        releaseReservationForOrder(order);
    }

    /**
     * Releases an expired IN_PROGRESS checkout only after an administrator has
     * explicitly confirmed that no matching Razorpay order or payment exists.
     * The row lock prevents racing a late checkout response or webhook.
     */
    @Transactional
    public void cancelExpiredInProgressOrderAfterProviderAbsenceConfirmed(Long orderId) {
        Order order = orderRepository.findByIdForUpdate(orderId)
                .orElseThrow(() -> new IllegalArgumentException("Order not found."));

        LocalDateTime now = LocalDateTime.now();
        if (!"PENDING".equalsIgnoreCase(order.getOrderStatus())
                || !"PENDING".equalsIgnoreCase(order.getPaymentStatus())
                || !"IN_PROGRESS".equalsIgnoreCase(order.getPaymentCreationStatus())
                || !order.isStockReserved()
                || order.getReservationExpiresAt() == null
                || order.getReservationExpiresAt().isAfter(now.minusMinutes(10))
                || order.getOrderDate() == null
                || order.getOrderDate().isAfter(now.minusMinutes(10))
                || (order.getRazorpayOrderId() != null && !order.getRazorpayOrderId().isBlank())
                || (order.getRazorpayPaymentId() != null && !order.getRazorpayPaymentId().isBlank())) {
            throw new IllegalStateException(
                    "Order is not eligible for stale payment-creation recovery. No stock was released."
            );
        }

        order.setPaymentCreationStatus("FAILED");
        releaseReservationForOrder(order);
    }

    private void releaseReservationForOrder(Order order) {

        if (!order.isStockReserved()) {
            return;
        }

        String reservationType = order.getReservationType();

        if (VARIANT_INVENTORY.equalsIgnoreCase(
                reservationType == null ? "" : reservationType
        )) {
            releaseVariantReservation(order);

        } else if (reservationType == null
                || reservationType.isBlank()
                || LEGACY_PRODUCT.equalsIgnoreCase(reservationType)) {
            releaseLegacyProductReservation(order);

        } else {
            throw new IllegalStateException(
                    "Unknown reservation type. Stock was not released."
            );
        }

        order.setStockReserved(false);
        order.setReservationExpiresAt(null);
        order.setPaymentStatus("FAILED");
        order.setOrderStatus("CANCELLED");

        orderRepository.save(order);
    }

    private void releaseVariantReservation(Order order) {

        if (order.getInventoryLocationId() == null) {
            throw new IllegalStateException(
                    "Order has no inventory location. Manual reconciliation is required."
            );
        }

        Map<Long, Integer> quantities = new TreeMap<>();

        for (OrderItem item : order.getItems()) {

            if (item.getVariantId() == null
                    || item.getQuantity() == null
                    || item.getQuantity() <= 0) {
                throw new IllegalStateException(
                        "Order contains incomplete variant reservation details."
                );
            }

            quantities.merge(
                    item.getVariantId(),
                    item.getQuantity(),
                    (current, added) -> {
                        try {
                            return Math.addExact(current, added);
                        } catch (ArithmeticException exception) {
                            throw new IllegalStateException(
                                    "Order quantity exceeds the supported limit."
                            );
                        }
                    }
            );
        }

        for (Map.Entry<Long, Integer> entry : quantities.entrySet()) {

            Long variantId = entry.getKey();

            String idempotencyKey =
                    "ORDER-" + order.getId()
                            + "-VARIANT-" + variantId
                            + "-RELEASE";

            inventoryService.releaseReservation(
                    order.getInventoryLocationId(),
                    variantId,
                    entry.getValue(),
                    idempotencyKey,
                    null,
                    "Customer order reservation released",
                    ORDER_REFERENCE,
                    order.getId()
            );
        }
    }

    private void releaseLegacyProductReservation(Order order) {

        Map<Long, Integer> quantities = new TreeMap<>();

        for (OrderItem item : order.getItems()) {

            if (item.getProductId() == null
                    || item.getQuantity() == null
                    || item.getQuantity() <= 0) {
                throw new IllegalStateException(
                        "Legacy order contains incomplete product reservation details."
                );
            }

            quantities.merge(
                    item.getProductId(),
                    item.getQuantity(),
                    (current, added) -> {
                        try {
                            return Math.addExact(current, added);
                        } catch (ArithmeticException exception) {
                            throw new IllegalStateException(
                                    "Order quantity exceeds the supported limit."
                            );
                        }
                    }
            );
        }

        for (Map.Entry<Long, Integer> entry : quantities.entrySet()) {

            int updatedRows = productRepository.releaseStock(
                    entry.getKey(),
                    entry.getValue()
            );

            if (updatedRows != 1) {
                throw new IllegalStateException(
                        "Could not release legacy stock for product ID: "
                                + entry.getKey()
                );
            }
        }
    }

    // Prescription JSON saving.

    private String toPrescriptionJson(
            Map<String, Object> rx,
            String fileName,
            String lensKind
    ) {

        if (rx == null || rx.isEmpty()) {
            return null;
        }

        validatePrescriptionPayload(rx);

        if (fileName != null && fileName.length() > 255) {
            throw new IllegalArgumentException(
                    "Prescription file name is too long."
            );
        }

        Map<String, Object> out = new LinkedHashMap<>();

        if ("image".equalsIgnoreCase(text(rx.get("mode")))) {
            String fileId = urlText(rx.get("fileId"));
            if (!fileId.isBlank()) {
                if (prescriptionStorage == null || !prescriptionStorage.verifyUploadedAsset(rx)) {
                    throw new IllegalArgumentException("The uploaded prescription could not be verified.");
                }
                out.put("mode", "image");
                out.put("fileId", fileId);
                out.put("filePath", urlText(rx.get("filePath")));
                out.put("format", text(rx.get("format")).toLowerCase(java.util.Locale.ROOT));
                out.put("assetProof", tokenText(rx.get("assetProof")));
                out.put("imageName", fileName == null ? "" : fileName.trim());
            } else {
                throw new IllegalArgumentException("A valid ImageKit prescription upload is required.");
            }

        } else if ("contact".equalsIgnoreCase(lensKind)) {

            out.put("mode", "contact");
            out.put("right", cleanContactEye(rx.get("right")));
            out.put("left", cleanContactEye(rx.get("left")));

        } else {

            out.put("mode", "manual");

            out.put(
                    "sameForBothEyes",
                    Boolean.TRUE.equals(rx.get("sameForBothEyes"))
            );

            out.put(
                    "hasCylinder",
                    Boolean.TRUE.equals(rx.get("hasCylinder"))
            );

            out.put(
                    "needsAddition",
                    Boolean.TRUE.equals(rx.get("needsAddition"))
            );

            out.put("right", cleanEye(rx.get("right")));
            out.put("left", cleanEye(rx.get("left")));
        }

        try {
            return PRESCRIPTION_WRITER.writeValueAsString(out);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException(
                    "Unable to save the prescription.",
                    exception
            );
        }
    }

    static void validatePrescriptionPayload(Map<String, Object> prescription) {
        try {
            String serialized = PRESCRIPTION_WRITER.writeValueAsString(prescription);
            if (serialized.length() > 8192) {
                throw new IllegalArgumentException(
                        "Prescription details are too large."
                );
            }
        } catch (JsonProcessingException exception) {
            throw new IllegalArgumentException(
                    "Prescription details are invalid."
            );
        }

        int[] nodeCount = {0};
        validatePrescriptionValue(prescription, 0, nodeCount);
    }

    private static void validatePrescriptionValue(
            Object value,
            int depth,
            int[] nodeCount
    ) {
        nodeCount[0]++;
        if (nodeCount[0] > 60 || depth > 2) {
            throw new IllegalArgumentException(
                    "Prescription details are too complex."
            );
        }

        if (value == null || value instanceof Boolean || value instanceof Number) {
            return;
        }

        if (value instanceof String text) {
            if (text.length() > 2048) {
                throw new IllegalArgumentException(
                        "A prescription field is too long."
                );
            }
            return;
        }

        if (value instanceof Map<?, ?> map) {
            if (map.size() > 20) {
                throw new IllegalArgumentException(
                        "Prescription details contain too many fields."
                );
            }

            for (Map.Entry<?, ?> entry : map.entrySet()) {
                if (!(entry.getKey() instanceof String key)
                        || key.isBlank()
                        || key.length() > 40) {
                    throw new IllegalArgumentException(
                            "Prescription field name is invalid."
                    );
                }
                validatePrescriptionValue(entry.getValue(), depth + 1, nodeCount);
            }
            return;
        }

        throw new IllegalArgumentException(
                "Prescription details contain an unsupported value."
        );
    }

    private Map<String, String> cleanEye(Object raw) {

        Map<String, String> eye = new LinkedHashMap<>();

        for (String field : EYE_FIELDS) {

            Object value =
                    raw instanceof Map<?, ?> row
                            ? row.get(field)
                            : null;

            eye.put(field, text(value));
        }

        return eye;
    }

    private Map<String, String> cleanContactEye(Object raw) {

        if (!(raw instanceof Map<?, ?> row)) {
            return null;
        }

        Map<String, String> eye = new LinkedHashMap<>();

        for (String field : CONTACT_EYE_FIELDS) {
            eye.put(field, text(row.get(field)));
        }

        return eye;
    }

    private String tokenText(Object value) {
        if (value == null) return "";
        String result = String.valueOf(value).trim();
        return result.length() > 64 ? "" : result;
    }

    private String urlText(Object value) {

        if (value == null) {
            return "";
        }

        String result = String.valueOf(value).trim();

        return result.length() > 2048 ? "" : result;
    }

    private String text(Object value) {

        if (value == null) {
            return "";
        }

        String result = String.valueOf(value).trim();

        return result.length() > 40
                ? result.substring(0, 40)
                : result;
    }
}
