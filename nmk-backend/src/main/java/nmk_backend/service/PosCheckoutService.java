
package nmk_backend.service;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import nmk_backend.dto.PosCheckoutRequest;
import nmk_backend.dto.PosPaymentRequest;
import nmk_backend.dto.PosSaleItemRequest;
import nmk_backend.dto.PosSaleResponse;
import nmk_backend.entity.*;
import nmk_backend.exception.InventoryNotFoundException;
import nmk_backend.repository.AdminRepository;
import nmk_backend.repository.InventoryLocationRepository;
import nmk_backend.repository.PosSaleRepository;
import nmk_backend.repository.ProductRepository;
import nmk_backend.repository.ProductVariantRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.security.MessageDigest;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Comparator;
import java.util.Set;
import java.util.Map;
import java.util.LinkedHashMap;
import java.util.TreeMap;
import java.util.List;
import java.time.LocalDateTime;

@Service
public class PosCheckoutService {

    private static final BigDecimal ZERO = new BigDecimal("0.00");
    private static final Set<String> PAYMENT_METHODS = Set.of("CASH", "UPI", "CARD");

    private final PosSaleRepository saleRepository;
    private final ProductRepository productRepository;
    private final ProductVariantRepository variantRepository;
    private final InventoryLocationRepository locationRepository;
    private final AdminRepository adminRepository;
    private final InventoryService inventoryService;
    private final PosShiftService shiftService;
    private final ObjectMapper objectMapper;
    private final AdminLocationAccessService locationAccessService;
    private final PrescriptionImageKitService prescriptionStorage;
    private final CustomerAccountService customerAccountService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired(required = false)
    private PosDeliveryOrderService deliveryOrderService;

    @Autowired(required = false)
    private WhatsAppBillService whatsAppBillService;

    @Autowired
    private CustomerIdentityService customerIdentityService;

    @Autowired(required = false)
    private PosInvoiceNumberService invoiceNumberService;

    // Compatibility constructor for callers that do not use prescription storage
    // or customer account linking.
    public PosCheckoutService(
            PosSaleRepository saleRepository,
            ProductRepository productRepository,
            ProductVariantRepository variantRepository,
            InventoryLocationRepository locationRepository,
            AdminRepository adminRepository,
            InventoryService inventoryService,
            PosShiftService shiftService,
            ObjectMapper objectMapper,
            AdminLocationAccessService locationAccessService
    ) {
        this(saleRepository, productRepository, variantRepository, locationRepository,
                adminRepository, inventoryService, shiftService, objectMapper,
                locationAccessService, null);
    }

    // Compatibility constructor retained for tests and callers that provide
    // prescription storage but do not use customer account linking.
    public PosCheckoutService(
            PosSaleRepository saleRepository,
            ProductRepository productRepository,
            ProductVariantRepository variantRepository,
            InventoryLocationRepository locationRepository,
            AdminRepository adminRepository,
            InventoryService inventoryService,
            PosShiftService shiftService,
            ObjectMapper objectMapper,
            AdminLocationAccessService locationAccessService,
            PrescriptionImageKitService prescriptionStorage
    ) {
        this.saleRepository = saleRepository;
        this.productRepository = productRepository;
        this.variantRepository = variantRepository;
        this.locationRepository = locationRepository;
        this.adminRepository = adminRepository;
        this.inventoryService = inventoryService;
        this.shiftService = shiftService;
        this.objectMapper = objectMapper;
        this.locationAccessService = locationAccessService;
        this.prescriptionStorage = prescriptionStorage;
        this.customerAccountService = null;
    }

    @Autowired
    public PosCheckoutService(
            PosSaleRepository saleRepository,
            ProductRepository productRepository,
            ProductVariantRepository variantRepository,
            InventoryLocationRepository locationRepository,
            AdminRepository adminRepository,
            InventoryService inventoryService,
            PosShiftService shiftService,
            ObjectMapper objectMapper,
            AdminLocationAccessService locationAccessService,
            PrescriptionImageKitService prescriptionStorage,
            CustomerAccountService customerAccountService
    ) {
        this.saleRepository = saleRepository;
        this.productRepository = productRepository;
        this.variantRepository = variantRepository;
        this.locationRepository = locationRepository;
        this.adminRepository = adminRepository;
        this.inventoryService = inventoryService;
        this.shiftService = shiftService;
        this.objectMapper = objectMapper;
        this.locationAccessService = java.util.Objects.requireNonNull(
                locationAccessService, "locationAccessService");
        this.prescriptionStorage = java.util.Objects.requireNonNull(
                prescriptionStorage, "prescriptionStorage");
        this.customerAccountService = customerAccountService;
    }

    // Legacy constructor retained for existing tests and standalone constructions.
    public PosCheckoutService(
            PosSaleRepository saleRepository,
            ProductRepository productRepository,
            ProductVariantRepository variantRepository,
            InventoryLocationRepository locationRepository,
            AdminRepository adminRepository,
            InventoryService inventoryService,
            PosShiftService shiftService,
            ObjectMapper objectMapper
    ) {
        this.saleRepository = saleRepository;
        this.productRepository = productRepository;
        this.variantRepository = variantRepository;
        this.locationRepository = locationRepository;
        this.adminRepository = adminRepository;
        this.inventoryService = inventoryService;
        this.shiftService = shiftService;
        this.objectMapper = objectMapper;
        this.locationAccessService = null;
        this.prescriptionStorage = null;
        this.customerAccountService = null;
    }

    @Transactional(readOnly = true)
    public Page<PosSaleResponse> getCustomerSales(
            String phone,
            Pageable pageable,
            String username,
            String role
    ) {
        String lastTen = normalizeIndianMobile(phone);
        Page<PosSale> sales;

        if (!"ADMIN".equalsIgnoreCase(role)) {
            var allowedLocations = locationAccessService.getAccessibleLocationIds(username, role);
            sales = allowedLocations.isEmpty()
                    ? Page.empty(pageable)
                    : saleRepository.findCustomerHistoryByPhoneAndLocationIdIn(
                            lastTen, allowedLocations, pageable);
        } else {
            sales = saleRepository.findCustomerHistoryByPhone(lastTen, pageable);
        }

        List<Long> productIds = sales.getContent().stream()
                .flatMap(sale -> sale.getItems().stream())
                .map(PosSaleItem::getProductId)
                .distinct()
                .toList();
        Map<Long, String> productCategories = productRepository.findAllById(productIds).stream()
                .collect(java.util.stream.Collectors.toMap(
                        Product::getId, product -> product.getCategory() == null ? "" : product.getCategory()));
        return sales.map(sale -> PosSaleResponse.from(sale, productCategories));
    }

    @Transactional(readOnly = true)
    public Map<String, Object> getPrescriptionAccess(
            Long saleId,
            Long itemId,
            String username,
            String role
    ) {
        PosSale sale = saleRepository.findById(saleId)
                .orElseThrow(() -> new InventoryNotFoundException("POS sale was not found"));

        locationAccessService.assertCanAccess(username, role, sale.getLocationId());

        PosSaleItem item = sale.getItems().stream()
                .filter(candidate -> itemId.equals(candidate.getId()))
                .findFirst()
                .orElseThrow(() -> new InventoryNotFoundException("POS sale item was not found"));

        if (item.getPrescriptionJson() == null || item.getPrescriptionJson().isBlank()) {
            throw new IllegalArgumentException("This sale item has no saved prescription.");
        }

        try {
            Map<String, Object> prescription = objectMapper.readValue(
                    item.getPrescriptionJson(), new TypeReference<Map<String, Object>>() {});

            if (!"image".equalsIgnoreCase(String.valueOf(prescription.get("mode")))) {
                throw new IllegalArgumentException(
                        "This item has manually entered power details, not an uploaded file.");
            }

            String fileId = String.valueOf(prescription.getOrDefault("fileId", ""));

            if (!fileId.isBlank()) {
                return Map.of(
                        "url", prescriptionStorage.createPrivateDownloadUrl(prescription),
                        "expiresInSeconds", 300);
            }

            throw new IllegalArgumentException("The saved ImageKit prescription file is unavailable.");

        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("The saved prescription could not be read.", exception);
        }
    }

    @Transactional(readOnly = true)
    public Page<PosSaleResponse> getSales(Long locationId, Pageable pageable) {
        return getSales(locationId, pageable, null, null);
    }

    @Transactional(readOnly = true)
    public Page<PosSaleResponse> getSales(
            Long locationId, Pageable pageable, String username, String role) {
        return getSales(locationId, null, null, pageable, username, role);
    }

    @Transactional(readOnly = true)
    public Page<PosSaleResponse> getSales(
            Long locationId,
            LocalDateTime from,
            LocalDateTime to,
            Pageable pageable,
            String username,
            String role
    ) {
        Page<PosSale> sales;

        if (locationId != null) {
            locationAccessService.assertCanAccess(username, role, locationId);
            sales = from == null && to == null
                    ? saleRepository.findByLocationId(locationId, pageable)
                    : saleRepository.findByLocationIdAndCreatedAtRange(locationId, from, to, pageable);

        } else if (!"ADMIN".equalsIgnoreCase(role)) {
            var allowedLocations = locationAccessService.getAccessibleLocationIds(username, role);
            sales = allowedLocations.isEmpty()
                    ? Page.empty(pageable)
                    : from == null && to == null
                    ? saleRepository.findByLocationIdIn(allowedLocations, pageable)
                    : saleRepository.findByLocationIdInAndCreatedAtRange(
                            allowedLocations, from, to, pageable);

        } else {
            sales = from == null && to == null
                    ? saleRepository.findAll(pageable)
                    : saleRepository.findAllByCreatedAtRange(from, to, pageable);
        }

        List<Long> productIds = sales.getContent().stream()
                .flatMap(sale -> sale.getItems().stream())
                .map(PosSaleItem::getProductId)
                .distinct()
                .toList();
        Map<Long, String> productCategories = productRepository.findAllById(productIds).stream()
                .collect(java.util.stream.Collectors.toMap(
                        Product::getId,
                        product -> product.getCategory() == null ? "" : product.getCategory()));
        return sales.map(sale -> PosSaleResponse.from(sale, productCategories));
    }

    private PosSaleResponse toSaleResponseWithCategories(PosSale sale) {
        List<Long> productIds = sale.getItems().stream()
                .map(PosSaleItem::getProductId)
                .distinct()
                .toList();
        Map<Long, String> productCategories = productRepository.findAllById(productIds).stream()
                .collect(java.util.stream.Collectors.toMap(
                        Product::getId,
                        product -> product.getCategory() == null ? "" : product.getCategory()));
        return PosSaleResponse.from(sale, productCategories);
    }

    @Transactional(readOnly = true)
    public PosSaleResponse getSale(Long saleId) {
        return getSale(saleId, null, null);
    }

    @Transactional(readOnly = true)
    public PosSaleResponse getSale(Long saleId, String username, String role) {
        PosSale sale = saleRepository.findById(saleId)
                .orElseThrow(() -> new InventoryNotFoundException("POS sale was not found"));

        locationAccessService.assertCanAccess(username, role, sale.getLocationId());
        return toSaleResponseWithCategories(sale);
    }

    @Transactional(readOnly = true)
    public PosSaleResponse reconcileCheckout(String idempotencyKey, String username, String role) {
        if (idempotencyKey == null || idempotencyKey.isBlank() || idempotencyKey.length() > 150) {
            throw new IllegalArgumentException("A valid checkout key is required.");
        }
        PosSale sale = saleRepository.findByIdempotencyKey(idempotencyKey.trim()).orElse(null);
        if (sale == null) {
            return null;
        }
        String normalizedRole = role == null ? "" : role.trim().toUpperCase(Locale.ROOT);
        if ("CASHIER".equals(normalizedRole)
                && !sale.getCashierUsername().equalsIgnoreCase(username)) {
            throw new IllegalArgumentException("This checkout belongs to another cashier.");
        }
        locationAccessService.assertCanAccess(username, normalizedRole, sale.getLocationId());
        return toSaleResponseWithCategories(sale);
    }

    @Transactional
    public PosSaleResponse checkout(PosCheckoutRequest request, String authenticatedUsername) {
        return checkout(request, authenticatedUsername, "CASHIER");
    }

    @Transactional
    public PosSaleResponse checkout(
            PosCheckoutRequest request,
            String authenticatedUsername,
            String authenticatedRole
    ) {
        return checkout(request, authenticatedUsername, authenticatedRole, Map.of());
    }

    @Transactional
    public PosSaleResponse checkout(
            PosCheckoutRequest request,
            String authenticatedUsername,
            String authenticatedRole,
            Map<Integer, BigDecimal> prepaidCashAmounts
    ) {
        return checkout(request, authenticatedUsername, authenticatedRole, prepaidCashAmounts, Map.of());
    }

    @Transactional
    public PosSaleResponse checkout(
            PosCheckoutRequest request,
            String authenticatedUsername,
            String authenticatedRole,
            Map<Integer, BigDecimal> prepaidCashAmounts,
            Map<Long, BigDecimal> agreedUnitPrices
    ) {
        Map<Integer, BigDecimal> prepaidAmounts = prepaidCashAmounts == null ? Map.of() : Map.copyOf(prepaidCashAmounts);
        Map<Long, BigDecimal> agreedPrices = agreedUnitPrices == null ? Map.of() : Map.copyOf(agreedUnitPrices);
        if (request == null) {
            throw new IllegalArgumentException("Checkout request is required");
        }
        if (authenticatedUsername == null || authenticatedUsername.isBlank()) {
            throw new IllegalArgumentException("Authenticated cashier is required");
        }
        if (request.getItems() == null || request.getItems().isEmpty()) {
            throw new IllegalArgumentException("At least one sale item is required");
        }
        if (request.getPayments() != null
                && request.getPayments().stream().anyMatch(java.util.Objects::isNull)) {
            throw new IllegalArgumentException("Payment rows cannot be null");
        }
        if (request.getItems().size() > 100) {
            throw new IllegalArgumentException("A checkout cannot contain more than 100 item lines");
        }
        if (request.getPayments() != null && request.getPayments().size() > 3) {
            throw new IllegalArgumentException("A checkout can contain at most three payment methods");
        }
        if (request.getItems().stream().anyMatch(item ->
                item == null || item.getProductId() == null || item.getProductId() <= 0
                        || item.getVariantId() == null || item.getVariantId() <= 0
                        || item.getQuantity() == null || item.getQuantity() <= 0)) {
            throw new IllegalArgumentException(
                    "Every sale item needs positive product, variant and quantity values");
        }

        String role = authenticatedRole == null
                ? "" : authenticatedRole.trim().toUpperCase(Locale.ROOT);

        if (!Set.of("ADMIN", "MANAGER", "CASHIER").contains(role)) {
            throw new IllegalArgumentException("A valid POS staff role is required");
        }

        BigDecimal discount = money(request.getDiscountAmount(), "Discount");

        if (discount.compareTo(ZERO) < 0) {
            throw new IllegalArgumentException("Discount cannot be negative");
        }
        if (discount.compareTo(ZERO) > 0 && "CASHIER".equals(role)) {
            throw new IllegalArgumentException(
                    "Only ADMIN or MANAGER staff may apply a sale discount");
        }
        // A sale discount does not require a reason. Keep accepting a legacy
        // reason field for in-flight retries from older POS clients.
        String discountReason = trimToNull(request.getDiscountReason());
        if (discountReason != null && discountReason.length() > 500) {
            throw new IllegalArgumentException("Discount reason cannot exceed 500 characters");
        }
        if (discount.compareTo(ZERO) == 0 && discountReason != null) {
            throw new IllegalArgumentException("Discount reason is only allowed when a sale discount is applied");
        }

        locationAccessService.assertCanAccess(
                authenticatedUsername, role, request.getLocationId());

        String idempotencyKey = normalizeIdempotencyKey(request.getIdempotencyKey());
        String fingerprint = fingerprint(request, authenticatedUsername);

        var previousSale = saleRepository.findByIdempotencyKey(idempotencyKey);

        if (previousSale.isPresent()) {
            PosSale existing = previousSale.get();

            if (!fingerprint.equals(existing.getRequestFingerprint())) {
                throw new IllegalArgumentException(
                        "This idempotency key was already used with different checkout details");
            }

            return toSaleResponseWithCategories(existing);
        }

        InventoryLocation location = locationRepository.findByIdForUpdate(request.getLocationId())
                .orElseThrow(() -> new InventoryNotFoundException(
                        "Inventory location was not found"));

        if (!location.isActive()) {
            throw new IllegalArgumentException("Inventory location is inactive");
        }

        PosShift shift = shiftService.requireOpenShift(
                request.getShiftId(), location.getId(), authenticatedUsername);

        var saleAfterLock = saleRepository.findByIdempotencyKeyForUpdate(idempotencyKey);

        if (saleAfterLock.isPresent()) {
            PosSale existing = saleAfterLock.get();

            if (!fingerprint.equals(existing.getRequestFingerprint())) {
                throw new IllegalArgumentException(
                        "This idempotency key was already used with different checkout details");
            }

            return PosSaleResponse.from(existing);
        }

        Admin cashier = adminRepository.findByUsername(authenticatedUsername)
                .orElseThrow(() -> new IllegalArgumentException(
                        "Authenticated admin account was not found"));

        validateCustomer(request);

        PosSale sale = new PosSale();
        sale.setLocationId(location.getId());
        sale.setShiftId(shift.getId());
        sale.setCashierUsername(authenticatedUsername);
        sale.setCustomerName(trimToNull(request.getCustomerName()));

        String normalizedCustomerPhone = trimToNull(request.getCustomerPhone()) == null
                ? null : normalizeIndianMobile(request.getCustomerPhone());

        sale.setCustomerPhone(normalizedCustomerPhone);

        sale.setCustomerId(normalizedCustomerPhone == null
                ? null : customerIdentityService.getOrCreateCustomerId(normalizedCustomerPhone));

        if (customerAccountService != null && normalizedCustomerPhone != null) {
            sale.setCustomer(customerAccountService.findOrCreate(
                    request.getCustomerName(), null, normalizedCustomerPhone));
        }

        sale.setDiscountAmount(discount);
        sale.setDiscountReason(discountReason);
        sale.setIdempotencyKey(idempotencyKey);
        sale.setRequestFingerprint(fingerprint);

        BigDecimal subtotal = ZERO;
        Set<Long> seenVariantIds = new HashSet<>();

        var sortedItems = request.getItems().stream()
                .sorted(Comparator.comparing(PosSaleItemRequest::getProductId)
                        .thenComparing(PosSaleItemRequest::getVariantId))
                .toList();

        for (PosSaleItemRequest itemRequest : sortedItems) {
            if (itemRequest == null
                    || itemRequest.getProductId() == null
                    || itemRequest.getVariantId() == null
                    || itemRequest.getQuantity() == null
                    || itemRequest.getQuantity() <= 0) {
                throw new IllegalArgumentException(
                        "Every sale item needs valid product, variant and quantity values");
            }

            if (!seenVariantIds.add(itemRequest.getVariantId())) {
                throw new IllegalArgumentException(
                        "A product variant can appear only once in a checkout");
            }

            Product product = productRepository.findByIdForUpdate(itemRequest.getProductId())
                    .orElseThrow(() -> new InventoryNotFoundException(
                            "Product " + itemRequest.getProductId() + " was not found"));

            ProductVariant variant = variantRepository.findByIdForUpdate(itemRequest.getVariantId())
                    .orElseThrow(() -> new InventoryNotFoundException(
                            "Product variant " + itemRequest.getVariantId() + " was not found"));

            if (!variant.getProduct().getId().equals(product.getId())) {
                throw new IllegalArgumentException(
                        "The selected variant does not belong to the selected product");
            }

            if (!product.isActive() || !variant.isActive()) {
                throw new IllegalArgumentException(
                        "Inactive products or variants cannot be sold");
            }

            String saleType = trimToNull(itemRequest.getSaleType());
            if (saleType == null) {
                if ("contact".equalsIgnoreCase(trimToNull(itemRequest.getLensKind()))
                        || "Contact Lens".equalsIgnoreCase(trimToNull(itemRequest.getPrescriptionType()))) {
                    saleType = "CONTACT_LENS";
                } else {
                    String category = product.getCategory() == null
                            ? "" : product.getCategory().trim().toLowerCase(Locale.ROOT);
                    if ("Frame Only".equalsIgnoreCase(trimToNull(itemRequest.getPrescriptionType()))) {
                        saleType = "FRAME_ONLY";
                    } else if (category.contains("eyeglass") || category.contains("power sunglasses")) {
                        saleType = "FRAME_AND_LENS";
                    } else if (category.contains("lens")) {
                        saleType = "LENS_ONLY";
                    } else {
                        saleType = "STANDARD";
                    }
                }
            }
            saleType = saleType.toUpperCase(Locale.ROOT);
            if (!Set.of("FRAME_AND_LENS", "LENS_ONLY", "FRAME_ONLY", "CONTACT_LENS", "STANDARD").contains(saleType)) {
                throw new IllegalArgumentException("Select a valid optical sale type.");
            }
            String productCategory = product.getCategory() == null
                    ? "" : product.getCategory().trim().toLowerCase(Locale.ROOT);
            if (productCategory.contains("lens") && !productCategory.contains("contact lens")
                    && !"LENS_ONLY".equals(saleType)) {
                throw new IllegalArgumentException("Optical lens products must be sold as Lens Only.");
            }
            if (productCategory.contains("contact lens") && !"CONTACT_LENS".equals(saleType)) {
                throw new IllegalArgumentException("Contact lens products must use the Contact Lens sale type.");
            }
            if ("LENS_ONLY".equals(saleType)
                    && (!productCategory.contains("lens") || productCategory.contains("contact lens"))) {
                throw new IllegalArgumentException(
                        "Lens Only sales must use a lens product from the lens inventory category.");
            }
            if ("CONTACT_LENS".equals(saleType) && !productCategory.contains("contact lens")) {
                throw new IllegalArgumentException("Contact lens sales must use a contact lens inventory product.");
            }
            if ("FRAME_ONLY".equals(saleType) && productCategory.contains("lens")) {
                throw new IllegalArgumentException("A lens inventory item cannot be sold as Frame Only.");
            }
            if ("FRAME_ONLY".equals(saleType)
                    && !"Frame Only".equalsIgnoreCase(trimToNull(itemRequest.getPrescriptionType()))) {
                throw new IllegalArgumentException("Frame Only sale type must not include a lens prescription.");
            }
            if ("LENS_ONLY".equals(saleType)) {
                Map<String, Object> lensDetails = itemRequest.getLensDetails();
                String lensBrand = lensDetails != null && lensDetails.get("brand") instanceof String brand
                        ? trimToNull(brand) : null;
                String lensMaterial = lensDetails != null && lensDetails.get("material") instanceof String material
                        ? trimToNull(material) : null;
                String lensIndex = lensDetails != null && lensDetails.get("index") instanceof String index
                        ? trimToNull(index) : null;
                if (lensBrand == null || lensBrand.length() > 100
                        || lensMaterial == null || lensMaterial.length() > 100
                        || (lensIndex != null && lensIndex.length() > 30)) {
                    throw new IllegalArgumentException("Lens Only sales require a valid lens brand and material; index must be 30 characters or fewer.");
                }
            }
            validateRequiredPrescription(product, itemRequest);

            BigDecimal framePrice = agreedPrices.get(itemRequest.getVariantId());
            if (framePrice == null) {
                framePrice = variant.getSellingPriceOverride() != null
                        ? variant.getSellingPriceOverride()
                        : product.getPrice();
            }

            if (framePrice == null || framePrice.compareTo(ZERO) <= 0) {
                throw new IllegalArgumentException(
                        "Product has no valid selling price: " + product.getName());
            }

            BigDecimal coatingTotal = ZERO;

            if (itemRequest.getCoatings() != null) {
                if (itemRequest.getCoatings().size() > 20) {
                    throw new IllegalArgumentException(
                            "A sale item can contain at most 20 coating entries.");
                }

                for (Map<String, Object> coating : itemRequest.getCoatings()) {
                    if (coating == null) {
                        throw new IllegalArgumentException("Coating entries cannot be empty.");
                    }

                    String type = coating.get("type") instanceof String value
                            ? trimToNull(value) : null;
                    String brand = coating.get("brand") instanceof String value
                            ? trimToNull(value) : null;

                    if (type == null || type.length() > 100
                            || brand == null || brand.length() > 100) {
                        throw new IllegalArgumentException(
                                "Each coating needs a type and lens brand (maximum 100 characters each).");
                    }

                    String material = coating.get("material") instanceof String value
                            ? trimToNull(value) : null;
                    String index = coating.get("index") instanceof String value
                            ? trimToNull(value) : null;
                    if ((material != null && material.length() > 100)
                            || (index != null && index.length() > 30)) {
                        throw new IllegalArgumentException(
                                "Coating material must be at most 100 characters and index at most 30 characters.");
                    }

                    Object rawPrice = coating.get("price");

                    if (rawPrice == null) {
                        throw new IllegalArgumentException("Each coating needs a price.");
                    }

                    BigDecimal price;

                    try {
                        price = new BigDecimal(String.valueOf(rawPrice));
                    } catch (NumberFormatException ex) {
                        throw new IllegalArgumentException("Coating price must be a valid amount.");
                    }

                    if (price.compareTo(ZERO) < 0 || price.scale() > 2 || price.precision() > 10) {
                        throw new IllegalArgumentException(
                                "Coating price must be non-negative and have at most two decimal places.");
                    }

                    coatingTotal = coatingTotal.add(price);
                }
            }

            BigDecimal unitPrice = framePrice.add(coatingTotal).setScale(2);
            BigDecimal lineTotal = unitPrice.multiply(
                    BigDecimal.valueOf(itemRequest.getQuantity())).setScale(2);

            subtotal = subtotal.add(lineTotal);

            PosSaleItem saleItem = new PosSaleItem();
            saleItem.setSale(sale);
            saleItem.setProductId(product.getId());
            saleItem.setVariantId(variant.getId());
            saleItem.setSku(variant.getSku());
            saleItem.setProductName(product.getName());
            saleItem.setVariantName(variant.getVariantName());
            saleItem.setVariantAttributesJson(serializeAttributes(variant));
            saleItem.setQuantity(itemRequest.getQuantity());
            saleItem.setSaleType(saleType);
            saleItem.setLensDetailsJson(serializeMap(itemRequest.getLensDetails()));
            saleItem.setPrescriptionType(trimToNull(itemRequest.getPrescriptionType()));
            saleItem.setLensType(trimToNull(itemRequest.getLensType()));
            saleItem.setPhotochromic(itemRequest.getPhotochromic());
            saleItem.setPrescriptionJson(serializePosPrescription(itemRequest));
            saleItem.setUnitPrice(unitPrice);
            saleItem.setLineTotal(lineTotal);

            sale.getItems().add(saleItem);
        }

        if (discount.compareTo(subtotal) > 0) {
            throw new IllegalArgumentException("Discount cannot exceed the sale subtotal");
        }

        BigDecimal walletPercent = request.getWalletCreditPercent() == null
                ? ZERO : request.getWalletCreditPercent();

        BigDecimal walletRedeem = money(request.getWalletRedeemAmount(), "Wallet redemption");

        if (walletPercent.compareTo(ZERO) < 0
                || walletPercent.compareTo(new BigDecimal("100")) > 0) {
            throw new IllegalArgumentException(
                    "Wallet credit percentage must be between 0 and 100.");
        }

        if (walletRedeem.compareTo(ZERO) < 0) {
            throw new IllegalArgumentException("Wallet redemption cannot be negative.");
        }

        String customerKey = trimToNull(request.getCustomerPhone()) == null
                ? null : normalizeIndianMobile(request.getCustomerPhone());

        if ((walletPercent.compareTo(ZERO) > 0 || walletRedeem.compareTo(ZERO) > 0)
                && customerKey == null) {
            throw new IllegalArgumentException(
                    "A registered customer mobile number is required to earn or redeem wallet money.");
        }

        BigDecimal walletBalance = ZERO;

        if (customerKey != null
                && (walletPercent.compareTo(ZERO) > 0 || walletRedeem.compareTo(ZERO) > 0)) {
            jdbcTemplate.update(
                    "INSERT INTO customer_wallet_accounts (customer_key, balance) VALUES (?, 0.00) "
                            + "ON DUPLICATE KEY UPDATE customer_key = VALUES(customer_key)",
                    customerKey);

            walletBalance = jdbcTemplate.queryForObject(
                    "SELECT balance FROM customer_wallet_accounts WHERE customer_key = ? FOR UPDATE",
                    BigDecimal.class, customerKey);
        }

        if (walletRedeem.compareTo(walletBalance) > 0) {
            throw new IllegalArgumentException(
                    "Wallet balance is insufficient. Available: " + walletBalance);
        }

        BigDecimal walletEarned = subtotal.multiply(walletPercent)
                .divide(new BigDecimal("100"), 2, java.math.RoundingMode.HALF_UP);

        BigDecimal amountAfterDiscount = subtotal.subtract(discount).setScale(2);
        if (walletRedeem.compareTo(amountAfterDiscount) > 0) {
            throw new IllegalArgumentException(
                    "Wallet redemption cannot exceed the amount due after discount.");
        }

        BigDecimal grandTotal = amountAfterDiscount.subtract(walletRedeem).setScale(2);

        if (grandTotal.compareTo(ZERO) < 0) {
            throw new IllegalArgumentException("Sale total cannot be negative");
        }

        BigDecimal balanceDue = validateAndAttachPayments(request, sale, grandTotal);

        if (walletEarned.compareTo(ZERO) > 0 && balanceDue.compareTo(ZERO) > 0) {
            throw new IllegalArgumentException(
                    "Wallet rewards can be credited only when the bill is fully paid.");
        }

        sale.setSubtotal(subtotal.setScale(2));
        sale.setGrandTotal(grandTotal);
        sale.setBalanceDue(balanceDue);
        sale.setWalletAmountEarned(walletEarned);
        sale.setWalletAmountRedeemed(walletRedeem);

        if (invoiceNumberService != null) {
            sale.setInvoiceNumber(invoiceNumberService.nextInvoiceNumber());
        }

        saleRepository.saveAndFlush(sale);

        // Delivery tracking is linked to the completed POS sale; payment and collection remain separate.
        if (deliveryOrderService != null) {
            deliveryOrderService.createFromSale(sale.getId(), authenticatedUsername);
        }

        if (customerKey != null
                && (walletEarned.compareTo(ZERO) > 0 || walletRedeem.compareTo(ZERO) > 0)) {
            BigDecimal nextWalletBalance = walletBalance.subtract(walletRedeem)
                    .add(walletEarned).setScale(2);

            jdbcTemplate.update(
                    "UPDATE customer_wallet_accounts SET balance = ? WHERE customer_key = ?",
                    nextWalletBalance, customerKey);

            if (walletRedeem.compareTo(ZERO) > 0) {
                jdbcTemplate.update(
                        "INSERT INTO customer_wallet_transactions "
                                + "(customer_key, transaction_type, amount, reference_key, sale_id) "
                                + "VALUES (?, 'REDEEM', ?, ?, ?)",
                        customerKey, walletRedeem,
                        "POS-WALLET-REDEEM:" + idempotencyKey, sale.getId());
            }

            if (walletEarned.compareTo(ZERO) > 0) {
                jdbcTemplate.update(
                        "INSERT INTO customer_wallet_transactions "
                                + "(customer_key, transaction_type, amount, reference_key, sale_id) "
                                + "VALUES (?, 'EARN', ?, ?, ?)",
                        customerKey, walletEarned,
                        "POS-WALLET-EARN:" + idempotencyKey, sale.getId());
            }
        }

        int paymentIndex = 0;

        for (PosPayment payment : sale.getPayments()) {
            BigDecimal cashToRecord = payment.getAmount().subtract(prepaidAmounts.getOrDefault(paymentIndex, ZERO)).max(ZERO);
            if ("CASH".equals(payment.getPaymentMethod()) && cashToRecord.compareTo(ZERO) > 0) {
                shiftService.recordCashSale(
                        shift,
                        cashToRecord,
                        "POS-CASH:" + idempotencyKey + ":" + paymentIndex,
                        authenticatedUsername,
                        sale.getId());
            }
            paymentIndex++;
        }

        for (PosSaleItem item : sale.getItems()) {
            String movementKey = "POS:" + idempotencyKey + ":" + item.getVariantId();

            inventoryService.sellStockByAdmin(
                    location.getId(),
                    item.getVariantId(),
                    item.getQuantity(),
                    movementKey,
                    cashier.getId(),
                    "POS sale " + sale.getInvoiceNumber(),
                    "POS_SALE",
                    sale.getId());

            item.setUnitCostSnapshot(
                    inventoryService.getAverageUnitCost(location.getId(), item.getVariantId()));
        }

        if (whatsAppBillService != null) {
            whatsAppBillService.enqueueForSale(sale.getId(), sale.getCustomerPhone());
        }

        // Return the same enriched sale representation used by Sales History.
        // The plain mapper omits product categories, causing the immediate invoice
        // to show "--" while reopening the same sale from history shows its category.
        return toSaleResponseWithCategories(sale);
    }

    public void validatePrescriptionOrderItem(PosSaleItemRequest item) {
        if (item == null || item.getProductId() == null) {
            throw new IllegalArgumentException("A product is required to validate the prescription.");
        }
        Product product = productRepository.findById(item.getProductId())
                .orElseThrow(() -> new InventoryNotFoundException("Prescription order product was not found."));
        validateRequiredPrescription(product, item);
        String category = product.getCategory() == null ? "" : product.getCategory().trim().toLowerCase(Locale.ROOT);
        if (category.contains("lens") && !category.contains("contact lens")) {
            Map<String,Object> details = item.getLensDetails();
            String brand = details != null && details.get("brand") instanceof String value ? trimToNull(value) : null;
            String material = details != null && details.get("material") instanceof String value ? trimToNull(value) : null;
            if (brand == null || material == null) {
                throw new IllegalArgumentException("Optical lens orders require lens brand and material details before saving.");
            }
        }
    }

    private void validateRequiredPrescription(Product product, PosSaleItemRequest item) {
        String category = product.getCategory() == null
                ? "" : product.getCategory().trim().toLowerCase(Locale.ROOT);

        Map<String, Object> prescription = item.getPrescription();

        if (category.contains("contact lens")) {
            if (!"contact".equalsIgnoreCase(trimToNull(item.getLensKind()))
                    || prescription == null
                    || !"contact".equalsIgnoreCase(String.valueOf(prescription.get("mode")))
                    || !"Contact Lens".equalsIgnoreCase(trimToNull(item.getPrescriptionType()))) {
                throw new IllegalArgumentException(
                        "Contact lens sales require a complete contact-lens prescription.");
            }

            Map<?, ?> right = prescription.get("right") instanceof Map<?, ?> rightValue
                    ? rightValue : null;
            Map<?, ?> left = prescription.get("left") instanceof Map<?, ?> leftValue
                    ? leftValue : null;

            if (right == null && left == null) {
                throw new IllegalArgumentException(
                        "Select at least one eye for the contact lens prescription.");
            }

            int totalBoxes = 0;
            totalBoxes += validateContactEye(right, "right");
            totalBoxes += validateContactEye(left, "left");

            if (totalBoxes != item.getQuantity()) {
                throw new IllegalArgumentException(
                        "Contact lens sale quantity must equal the total number of prescribed boxes.");
            }
            return;
        }

        if (!category.contains("eyeglass") && !category.contains("lens")) {
            return;
        }

        String type = trimToNull(item.getPrescriptionType());

        if (type == null) {
            throw new IllegalArgumentException(
                    "Select Frame Only or a prescription type for this eyeglass item.");
        }

        if ("Frame Only".equalsIgnoreCase(type)) {
            if (prescription != null && !prescription.isEmpty()) {
                throw new IllegalArgumentException(
                        "Frame Only items cannot include prescription power details.");
            }
            return;
        }

        if (!Set.of("Single Vision", "Progressive", "Bifocal").contains(type)) {
            throw new IllegalArgumentException("Select a supported eyeglass prescription type.");
        }

        if (prescription == null || prescription.isEmpty()) {
            throw new IllegalArgumentException(
                    "Eyeglass sales require saved manual or uploaded prescription details.");
        }

        if (!Boolean.TRUE.equals(prescription.get("confirmedByCashier"))) {
            throw new IllegalArgumentException(
                    "Confirm the eyeglass prescription details before completing checkout.");
        }

        String mode = String.valueOf(prescription.getOrDefault("mode", "manual"))
                .trim().toLowerCase(Locale.ROOT);

        if ("image".equals(mode)) {
            return;
        }

        if (!"manual".equals(mode)) {
            throw new IllegalArgumentException(
                    "Eyeglass prescription mode must be manual or image.");
        }

        boolean sameForBothEyes = Boolean.TRUE.equals(prescription.get("sameForBothEyes"));
        boolean hasCylinder = Boolean.TRUE.equals(prescription.get("hasCylinder"));
        boolean needsAddition = Boolean.TRUE.equals(prescription.get("needsAddition"));

        validateManualEye(prescription.get("right"), "right", hasCylinder, needsAddition);

        if (!sameForBothEyes) {
            validateManualEye(prescription.get("left"), "left", hasCylinder, needsAddition);
        }
    }

    private int validateContactEye(Map<?, ?> eye, String label) {
        if (eye == null) return 0;

        if (prescriptionText(eye.get("sph")) == null) {
            throw new IllegalArgumentException(
                    "Select SPH for the " + label + " contact lens eye.");
        }

        int boxes = positiveInteger(
                eye.get("boxes"), "Contact lens boxes for the " + label + " eye");

        if (boxes > 6) {
            throw new IllegalArgumentException(
                    "Contact lens boxes per eye cannot exceed six.");
        }

        String cylinder = prescriptionText(eye.get("cyl"));
        String axis = prescriptionText(eye.get("axis"));

        if ((cylinder == null) != (axis == null)) {
            throw new IllegalArgumentException(
                    "Select both CYL and Axis, or leave both empty, for the " + label + " eye.");
        }

        if (axis != null) validateAxis(axis, label);

        return boxes;
    }

    private void validateManualEye(
            Object rawEye, String label, boolean hasCylinder, boolean needsAddition) {
        if (!(rawEye instanceof Map<?, ?> eye)
                || prescriptionText(eye.get("sph")) == null) {
            throw new IllegalArgumentException("Select SPH for the " + label + " eye.");
        }

        if (hasCylinder) {
            if (prescriptionText(eye.get("cyl")) == null) {
                throw new IllegalArgumentException("Select CYL for the " + label + " eye.");
            }
            validateAxis(eye.get("axis"), label);
        }

        if (needsAddition && prescriptionText(eye.get("add")) == null) {
            throw new IllegalArgumentException("Select ADD for the " + label + " eye.");
        }
    }

    private String prescriptionText(Object value) {
        return value == null ? null : trimToNull(String.valueOf(value));
    }

    private void validateAxis(Object rawAxis, String label) {
        int axis;

        try {
            String value = String.valueOf(rawAxis);
            if (!value.matches("\\d+")) throw new NumberFormatException();
            axis = Integer.parseInt(value);
        } catch (NumberFormatException exception) {
            throw new IllegalArgumentException(
                    "Enter a whole-number Axis from 0 to 180 for the " + label + " eye.");
        }

        if (axis < 0 || axis > 180) {
            throw new IllegalArgumentException(
                    "Axis must be between 0 and 180 for the " + label + " eye.");
        }
    }

    private int positiveInteger(Object rawValue, String field) {
        try {
            int value = new BigDecimal(String.valueOf(rawValue)).intValueExact();
            if (value <= 0) throw new ArithmeticException();
            return value;
        } catch (RuntimeException exception) {
            throw new IllegalArgumentException(field + " must be a positive whole number.");
        }
    }

    private String serializePosPrescription(PosSaleItemRequest itemRequest) {
        Map<String, Object> prescription = itemRequest.getPrescription();
        List<Map<String, Object>> coatings = itemRequest.getCoatings();

        if ((prescription == null || prescription.isEmpty())
                && (coatings == null || coatings.isEmpty())) {
            return null;
        }

        OrderService.validatePrescriptionPayload(prescription);

        String mode = prescription == null
                ? "none"
                : String.valueOf(prescription.getOrDefault("mode", "manual"))
                        .trim().toLowerCase(Locale.ROOT);

        Map<String, Object> saved = new LinkedHashMap<>();

        if (coatings != null && !coatings.isEmpty()) {
            List<Map<String, Object>> safeCoatings = coatings.stream().map(coating -> {
                Map<String, Object> safe = new LinkedHashMap<>();
                safe.put("type", trimToNull(String.valueOf(coating.get("type"))));
                safe.put("brand", trimToNull(String.valueOf(coating.get("brand"))));
                String material = coating.get("material") instanceof String value
                        ? trimToNull(value) : null;
                String index = coating.get("index") instanceof String value
                        ? trimToNull(value) : null;
                if (material != null) safe.put("material", material);
                if (index != null) safe.put("index", index);
                safe.put("price", new BigDecimal(
                        String.valueOf(coating.get("price"))).setScale(2));
                return safe;
            }).toList();

            saved.put("coatings", safeCoatings);
        }

        if (prescription == null || prescription.isEmpty()) {
            saved.put("mode", "none");

        } else if ("image".equals(mode)) {
            if (!prescriptionStorage.verifyUploadedAsset(prescription)) {
                throw new IllegalArgumentException(
                        "The uploaded prescription could not be verified.");
            }

            for (String key : Set.of("mode", "fileId", "filePath", "format",
                    "assetProof", "imageName", "confirmedByCashier", "oldPower", "arPower")) {
                if (prescription.containsKey(key)) saved.put(key, prescription.get(key));
            }

            String fileName = trimToNull(itemRequest.getPrescriptionFileName());

            if (fileName == null) {
                fileName = trimToNull(
                        String.valueOf(prescription.getOrDefault("imageName", "")));
            }

            if (fileName != null && fileName.length() > 255) {
                throw new IllegalArgumentException("Prescription file name is too long.");
            }

            saved.put("imageName", fileName == null ? "Prescription upload" : fileName);

        } else if ("contact".equals(mode)) {
            if (!"contact".equalsIgnoreCase(itemRequest.getLensKind())) {
                throw new IllegalArgumentException(
                        "Contact lens powers must use the contact prescription format.");
            }

            saved.put("mode", "contact");
            saved.put("right", prescription.get("right"));
            saved.put("left", prescription.get("left"));

        } else if ("manual".equals(mode)) {
            if ("contact".equalsIgnoreCase(itemRequest.getLensKind())) {
                throw new IllegalArgumentException(
                        "Contact lens powers must use the contact prescription format.");
            }

            for (String key : Set.of("mode", "sameForBothEyes", "hasCylinder",
                    "needsAddition", "confirmedByCashier", "right", "left", "oldPower", "arPower")) {
                if (prescription.containsKey(key)) saved.put(key, prescription.get(key));
            }

        } else if (!"none".equals(mode)) {
            throw new IllegalArgumentException(
                    "Prescription mode must be manual, contact or image.");
        }

        try {
            String json = objectMapper.writeValueAsString(saved);

            if (json.length() > 8192) {
                throw new IllegalArgumentException("Prescription details are too large.");
            }

            return json;

        } catch (JsonProcessingException exception) {
            throw new IllegalArgumentException("Prescription details are invalid.", exception);
        }
    }

    private BigDecimal validateAndAttachPayments(
            PosCheckoutRequest request,
            PosSale sale,
            BigDecimal grandTotal
    ) {
        BigDecimal paymentTotal = ZERO;
        Set<String> seenPaymentMethods = new HashSet<>();

        List<PosPaymentRequest> paymentRequests = request.getPayments() == null
                ? List.of() : request.getPayments();

        if (paymentRequests.isEmpty() && grandTotal.compareTo(ZERO) > 0) {
            throw new IllegalArgumentException(
                    "At least one payment is required unless the wallet covers the full bill.");
        }

        for (PosPaymentRequest paymentRequest : paymentRequests) {
            if (paymentRequest == null || paymentRequest.getPaymentMethod() == null) {
                throw new IllegalArgumentException("Every payment needs a payment method");
            }

            String method = paymentRequest.getPaymentMethod().trim().toUpperCase(Locale.ROOT);

            if (!PAYMENT_METHODS.contains(method)) {
                throw new IllegalArgumentException(
                        "Payment method must be CASH, UPI or CARD. Use multiple payment rows for split payments.");
            }

            if (!seenPaymentMethods.add(method)) {
                throw new IllegalArgumentException(
                        "Each payment method can appear only once in a split payment");
            }

            BigDecimal amount = money(paymentRequest.getAmount(), "Payment amount");

            if (amount.compareTo(ZERO) < 0) {
                throw new IllegalArgumentException("Payment amount cannot be negative");
            }

            if (amount.compareTo(ZERO) == 0 && grandTotal.compareTo(ZERO) > 0) {
                throw new IllegalArgumentException(
                        "Payment amount must be greater than zero unless the wallet covers the full bill.");
            }

            BigDecimal tendered = paymentRequest.getTenderedAmount();
            BigDecimal change = ZERO;

            if ("CASH".equals(method)) {
                if (tendered == null || tendered.compareTo(amount) < 0) {
                    throw new IllegalArgumentException(
                            "Cash tendered must be greater than or equal to the cash payment amount");
                }

                tendered = money(tendered, "Cash tendered");
                change = tendered.subtract(amount).setScale(2);

            } else if (tendered != null) {
                throw new IllegalArgumentException(
                        "Tendered amount is only supported for cash payments");
            }

            String reference = trimToNull(paymentRequest.getTransactionReference());

            if (reference != null && reference.length() > 150) {
                throw new IllegalArgumentException(
                        "Payment reference cannot exceed 150 characters");
            }

            if (amount.compareTo(ZERO) == 0 && grandTotal.compareTo(ZERO) == 0) {
                continue;
            }

            PosPayment payment = new PosPayment();
            payment.setSale(sale);
            payment.setPaymentMethod(method);
            payment.setAmount(amount);
            payment.setTenderedAmount(tendered);
            payment.setChangeAmount(change);
            payment.setTransactionReference(reference);

            sale.getPayments().add(payment);
            paymentTotal = paymentTotal.add(amount);
        }

        if (paymentTotal.compareTo(grandTotal) > 0) {
            throw new IllegalArgumentException(
                    "Payment amounts cannot exceed the sale total");
        }

        BigDecimal balanceDue = grandTotal.subtract(paymentTotal).setScale(2);

        if (balanceDue.compareTo(ZERO) > 0) {
            if (trimToNull(request.getCustomerPhone()) == null) {
                throw new IllegalArgumentException(
                        "Enter a valid customer mobile number to record an unpaid balance.");
            }

            normalizeIndianMobile(request.getCustomerPhone());
        }

        return balanceDue;
    }

    private void validateCustomer(PosCheckoutRequest request) {
        String name = trimToNull(request.getCustomerName());
        String phone = trimToNull(request.getCustomerPhone());

        if (name != null && name.length() > 150) {
            throw new IllegalArgumentException("Customer name cannot exceed 150 characters");
        }

        if ((name == null) != (phone == null)) {
            throw new IllegalArgumentException(
                    "Enter both customer name and mobile number, or leave both blank for a walk-in sale.");
        }

        if (phone != null) {
            normalizeIndianMobile(phone);
        }
    }

    private String normalizeIndianMobile(String phone) {
        String value = phone == null ? "" : phone.trim();

        if (value.isEmpty() || !value.matches("[+0-9()\\s-]+")) {
            throw new IllegalArgumentException(
                    "Enter a valid 10-digit Indian mobile number, optionally with the +91 country code.");
        }

        String digits = value.replaceAll("[^0-9]", "");

        if (digits.length() == 10) return digits;
        if (digits.length() == 12 && digits.startsWith("91")) {
            return digits.substring(2);
        }

        throw new IllegalArgumentException(
                "Enter a valid 10-digit Indian mobile number, optionally with the +91 country code.");
    }

    private BigDecimal money(BigDecimal value, String field) {
        if (value == null) {
            throw new IllegalArgumentException(field + " is required");
        }

        try {
            return value.setScale(2, java.math.RoundingMode.UNNECESSARY);
        } catch (ArithmeticException exception) {
            throw new IllegalArgumentException(
                    field + " can have at most 2 decimal places");
        }
    }

    private String normalizeIdempotencyKey(String key) {
        if (key == null || key.isBlank() || key.trim().length() > 100) {
            throw new IllegalArgumentException(
                    "A checkout idempotency key of 1 to 100 characters is required");
        }

        return key.trim();
    }

    private String fingerprint(PosCheckoutRequest request, String authenticatedUsername) {
        try {
            var items = request.getItems().stream()
                    .sorted(Comparator.comparing(PosSaleItemRequest::getProductId)
                            .thenComparing(PosSaleItemRequest::getVariantId))
                    .map(item -> new CheckoutFingerprintItem(
                            item.getProductId(),
                            item.getVariantId(),
                            item.getQuantity(),
                            trimToNull(item.getPrescriptionType()),
                            trimToNull(item.getLensType()),
                            item.getPhotochromic(),
                            trimToNull(item.getLensKind()),
                            trimToNull(item.getPrescriptionFileName()),
                            fingerprintCheckoutItem(item),
                            canonicalCoatings(item.getCoatings())
                    ))
                    .toList();

            var payments = (request.getPayments() == null
                    ? List.<PosPaymentRequest>of() : request.getPayments()).stream()
                    .map(payment -> new CheckoutFingerprintPayment(
                            payment.getPaymentMethod() == null
                                    ? null
                                    : payment.getPaymentMethod().trim().toUpperCase(Locale.ROOT),
                            canonicalAmount(payment.getAmount()),
                            canonicalAmount(payment.getTenderedAmount()),
                            trimToNull(payment.getTransactionReference())
                    ))
                    .sorted(Comparator
                            .comparing(CheckoutFingerprintPayment::paymentMethod,
                                    Comparator.nullsFirst(String::compareTo))
                            .thenComparing(CheckoutFingerprintPayment::amount,
                                    Comparator.nullsFirst(BigDecimal::compareTo))
                            .thenComparing(CheckoutFingerprintPayment::tenderedAmount,
                                    Comparator.nullsFirst(BigDecimal::compareTo))
                            .thenComparing(CheckoutFingerprintPayment::transactionReference,
                                    Comparator.nullsFirst(String::compareTo)))
                    .toList();

            String discountReason = trimToNull(request.getDiscountReason());
            Object canonicalRequest = discountReason == null
                    ? new LegacyCheckoutFingerprint(
                            request.getLocationId(),
                            request.getShiftId(),
                            authenticatedUsername.trim().toLowerCase(Locale.ROOT),
                            trimToNull(request.getCustomerName()),
                            trimToNull(request.getCustomerPhone()),
                            canonicalAmount(request.getDiscountAmount()),
                            canonicalAmount(request.getWalletCreditPercent()),
                            canonicalAmount(request.getWalletRedeemAmount()),
                            items,
                            payments)
                    : new CheckoutFingerprint(
                            request.getLocationId(),
                            request.getShiftId(),
                            authenticatedUsername.trim().toLowerCase(Locale.ROOT),
                            trimToNull(request.getCustomerName()),
                            trimToNull(request.getCustomerPhone()),
                            canonicalAmount(request.getDiscountAmount()),
                            discountReason,
                            canonicalAmount(request.getWalletCreditPercent()),
                            canonicalAmount(request.getWalletRedeemAmount()),
                            items,
                            payments);

            byte[] bytes = objectMapper.writeValueAsBytes(canonicalRequest);
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(bytes);

            return HexFormat.of().formatHex(digest);

        } catch (JsonProcessingException | java.security.NoSuchAlgorithmException exception) {
            throw new IllegalStateException(
                    "Unable to fingerprint POS checkout request", exception);
        }
    }

    private String fingerprintCheckoutItem(PosSaleItemRequest item) {
        String prescription = fingerprintPrescription(item.getPrescription());
        String saleType = trimToNull(item.getSaleType());
        String lensDetails = fingerprintPrescription(item.getLensDetails());
        if (saleType == null && lensDetails == null) return prescription;
        return String.valueOf(prescription) + "|saleType=" + String.valueOf(saleType)
                + "|lensDetails=" + String.valueOf(lensDetails);
    }

    private String fingerprintPrescription(Map<String, Object> prescription) {
        if (prescription == null || prescription.isEmpty()) return null;

        try {
            return objectMapper.writeValueAsString(
                    canonicalizePrescriptionValue(prescription));
        } catch (JsonProcessingException exception) {
            throw new IllegalArgumentException(
                    "Prescription details cannot be fingerprinted.", exception);
        }
    }

    private Object canonicalizePrescriptionValue(Object value) {
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> sorted = new TreeMap<>();

            for (Map.Entry<?, ?> entry : map.entrySet()) {
                sorted.put(
                        String.valueOf(entry.getKey()),
                        canonicalizePrescriptionValue(entry.getValue()));
            }

            return sorted;
        }

        if (value instanceof List<?> list) {
            return list.stream().map(this::canonicalizePrescriptionValue).toList();
        }

        return value;
    }

    private String canonicalCoatings(List<Map<String, Object>> coatings) {
        if (coatings == null || coatings.isEmpty()) {
            return null;
        }

        try {
            return objectMapper.writeValueAsString(
                    canonicalizePrescriptionValue(coatings));
        } catch (JsonProcessingException exception) {
            throw new IllegalArgumentException(
                    "Coating details cannot be fingerprinted.", exception);
        }
    }

    private BigDecimal canonicalAmount(BigDecimal value) {
        return value == null ? null : value.stripTrailingZeros();
    }

    private record LegacyCheckoutFingerprint(
            Long locationId,
            Long shiftId,
            String cashierUsername,
            String customerName,
            String customerPhone,
            BigDecimal discountAmount,
            BigDecimal walletCreditPercent,
            BigDecimal walletRedeemAmount,
            java.util.List<CheckoutFingerprintItem> items,
            java.util.List<CheckoutFingerprintPayment> payments
    ) {
    }

    private record CheckoutFingerprint(
            Long locationId,
            Long shiftId,
            String cashierUsername,
            String customerName,
            String customerPhone,
            BigDecimal discountAmount,
            String discountReason,
            BigDecimal walletCreditPercent,
            BigDecimal walletRedeemAmount,
            java.util.List<CheckoutFingerprintItem> items,
            java.util.List<CheckoutFingerprintPayment> payments
    ) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    private record CheckoutFingerprintItem(
            Long productId,
            Long variantId,
            Integer quantity,
            String prescriptionType,
            String lensType,
            Boolean photochromic,
            String lensKind,
            String prescriptionFileName,
            String prescriptionJson,
            String coatingsJson
    ) {
    }

    private record CheckoutFingerprintPayment(
            String paymentMethod,
            BigDecimal amount,
            BigDecimal tenderedAmount,
            String transactionReference
    ) {
    }

    private String serializeMap(Map<String, Object> value) {
        if (value == null || value.isEmpty()) return null;
        try {
            return objectMapper.writeValueAsString(canonicalizePrescriptionValue(value));
        } catch (JsonProcessingException exception) {
            throw new IllegalArgumentException("Lens details cannot be saved.", exception);
        }
    }

    private String serializeAttributes(ProductVariant variant) {
        try {
            return objectMapper.writeValueAsString(variant.getAttributes());
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException(
                    "Unable to snapshot product variant attributes", exception);
        }
    }

    private String trimToNull(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }

        return value.trim();
    }
}
