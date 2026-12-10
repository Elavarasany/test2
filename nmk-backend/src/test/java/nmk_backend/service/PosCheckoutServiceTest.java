package nmk_backend.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import nmk_backend.dto.PosCheckoutRequest;
import nmk_backend.dto.PosPaymentRequest;
import nmk_backend.dto.PosSaleItemRequest;
import nmk_backend.entity.*;
import nmk_backend.repository.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.jdbc.core.JdbcTemplate;

import java.math.BigDecimal;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class PosCheckoutServiceTest {

    private PosSaleRepository saleRepository;
    private ProductRepository productRepository;
    private ProductVariantRepository variantRepository;
    private InventoryLocationRepository locationRepository;
    private AdminRepository adminRepository;
    private InventoryService inventoryService;
    private PosShiftService shiftService;
    private ObjectMapper objectMapper;
    private AdminLocationAccessService locationAccessService;
    private PrescriptionCloudinaryService prescriptionStorage;
    private PosCheckoutService service;
    private CustomerIdentityService customerIdentityService;

    private Product product;
    private ProductVariant variant;
    private InventoryLocation location;
    private Admin cashier;
    private PosShift shift;

    @BeforeEach
    void setUp() {
        saleRepository = mock(PosSaleRepository.class);
        productRepository = mock(ProductRepository.class);
        variantRepository = mock(ProductVariantRepository.class);
        locationRepository = mock(InventoryLocationRepository.class);
        adminRepository = mock(AdminRepository.class);
        inventoryService = mock(InventoryService.class);
        when(inventoryService.getAverageUnitCost(anyLong(), anyLong())).thenReturn(new BigDecimal("40.0000"));
        shiftService = mock(PosShiftService.class);
        objectMapper = new ObjectMapper();
        locationAccessService = mock(AdminLocationAccessService.class);
        prescriptionStorage = mock(PrescriptionCloudinaryService.class);

        customerIdentityService = mock(CustomerIdentityService.class);
        when(customerIdentityService.getOrCreateCustomerId(anyString())).thenReturn("NMK-0001");

        service = new PosCheckoutService(
                saleRepository,
                productRepository,
                variantRepository,
                locationRepository,
                adminRepository,
                inventoryService,
                shiftService,
                objectMapper,
                locationAccessService,
                prescriptionStorage
        );
        ReflectionTestUtils.setField(service, "jdbcTemplate", mock(JdbcTemplate.class));
        ReflectionTestUtils.setField(service, "customerIdentityService", customerIdentityService);

        product = new Product();
        product.setId(10L);
        product.setName("Classic Frame");
        product.setPrice(new BigDecimal("100.00"));
        product.setActive(true);

        variant = new ProductVariant();
        variant.setId(20L);
        variant.setProduct(product);
        variant.setSku("FRAME-BLK");
        variant.setVariantName("Black");
        variant.setAttributes(Map.of("color", "Black"));
        variant.setActive(true);

        location = new InventoryLocation();
        location.setId(1L);
        location.setActive(true);

        cashier = new Admin();
        cashier.setId(7L);
        cashier.setUsername("admin");

        PosRegister register = new PosRegister();
        ReflectionTestUtils.setField(register, "id", 3L);
        register.setLocation(location);
        register.setRegisterCode("MAIN");
        shift = new PosShift();
        ReflectionTestUtils.setField(shift, "id", 99L);
        shift.setRegister(register);
        shift.setOpenedByUsername("admin");
        shift.setStatus("OPEN");
        when(shiftService.requireOpenShift(99L, 1L, "admin")).thenReturn(shift);

        when(locationRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(location));
        when(adminRepository.findByUsername("admin")).thenReturn(Optional.of(cashier));
        when(productRepository.findByIdForUpdate(10L)).thenReturn(Optional.of(product));
        when(variantRepository.findByIdForUpdate(20L)).thenReturn(Optional.of(variant));
        when(saleRepository.findByIdempotencyKey(anyString())).thenReturn(Optional.empty());
        doAnswer(invocation -> {
            PosSale sale = invocation.getArgument(0);
            ReflectionTestUtils.setField(sale, "id", 123L);
            if (sale.getInvoiceNumber() == null) {
                sale.setInvoiceNumber("NMK-20261119-TEST123456");
            }
            if (sale.getCreatedAt() == null) {
                ReflectionTestUtils.setField(sale, "createdAt", LocalDateTime.now());
            }
            return sale;
        }).when(saleRepository).saveAndFlush(any(PosSale.class));
    }

    @Test
    void getSalesAppliesDateRangeToAdminResults() {
        var pageable = org.springframework.data.domain.PageRequest.of(0, 20);
        var from = LocalDateTime.of(2026, 12, 1, 0, 0);
        var to = LocalDateTime.of(2026, 12, 3, 0, 0);
        when(saleRepository.findAllByCreatedAtRange(from, to, pageable))
                .thenReturn(org.springframework.data.domain.Page.empty(pageable));
        var result = service.getSales(null, from, to, pageable, "admin", "ADMIN");
        assertTrue(result.isEmpty());
        verify(saleRepository).findAllByCreatedAtRange(from, to, pageable);
        verify(saleRepository, never()).findAll(pageable);
    }

    @Test
    void getSalesAppliesDateRangeWithoutBypassingCashierLocationScope() {
        var pageable = org.springframework.data.domain.PageRequest.of(0, 20);
        var from = LocalDateTime.of(2026, 12, 1, 0, 0);
        var to = LocalDateTime.of(2026, 12, 2, 0, 0);
        when(locationAccessService.getAccessibleLocationIds("cashier", "CASHIER"))
                .thenReturn(List.of(1L));
        when(saleRepository.findByLocationIdInAndCreatedAtRange(List.of(1L), from, to, pageable))
                .thenReturn(org.springframework.data.domain.Page.empty(pageable));
        var result = service.getSales(null, from, to, pageable, "cashier", "CASHIER");
        assertTrue(result.isEmpty());
        verify(saleRepository).findByLocationIdInAndCreatedAtRange(List.of(1L), from, to, pageable);
        verify(saleRepository, never()).findAllByCreatedAtRange(from, to, pageable);
    }

    @Test
    void checkoutUsesServerPriceAndDeductsInventoryWithinSale() {
        PosCheckoutRequest request = validRequest();
        request.setCustomerName("Test Customer");
        request.setCustomerPhone("9876543210");

        var response = service.checkout(request, "admin");

        assertEquals("100.00", response.grandTotal().toPlainString());
        assertEquals("100.00", response.items().get(0).unitPrice().toPlainString());
        assertEquals("NMK", response.invoiceNumber().substring(0, 3));
        assertEquals(123L, response.id());
        assertEquals("NMK-0001", response.customerId());

        verify(inventoryService).sellStockByAdmin(
                eq(1L),
                eq(20L),
                eq(1),
                eq("POS:key-1:20"),
                eq(7L),
                startsWith("POS sale "),
                eq("POS_SALE"),
                eq(123L)
        );
        verify(saleRepository).saveAndFlush(any(PosSale.class));
        verify(shiftService).recordCashSale(
                same(shift), eq(new BigDecimal("100.00")),
                eq("POS-CASH:key-1:0"), eq("admin"), eq(123L)
        );
    }

    @Test
    void checkoutPersistsContactLensPrescriptionWithSaleItem() {
        PosCheckoutRequest request = validRequest();
        PosSaleItemRequest item = request.getItems().get(0);
        item.setPrescriptionType("Contact Lens");
        item.setLensKind("contact");
        Map<String, Object> right = new java.util.LinkedHashMap<>();
        right.put("sph", "-1.00");
        right.put("cyl", "");
        right.put("axis", "");
        right.put("boxes", 1);
        Map<String, Object> prescription = new java.util.LinkedHashMap<>();
        prescription.put("mode", "contact");
        prescription.put("right", right);
        prescription.put("left", null);
        item.setPrescription(prescription);

        var response = service.checkout(request, "admin");

        assertEquals("contact", response.items().get(0).prescription().get("mode"));
        assertEquals("Contact Lens", response.items().get(0).prescriptionType());
    }

    @Test
    void sameIdempotencyKeyAndSameRequestReturnsExistingSaleWithoutSellingAgain() throws Exception {
        PosCheckoutRequest request = validRequest();
        String fingerprint = ReflectionTestUtils.invokeMethod(
                service, "fingerprint", request, "admin"
        );
        assertNotNull(fingerprint);

        PosSale existing = new PosSale();
        ReflectionTestUtils.setField(existing, "id", 456L);
        existing.setInvoiceNumber("NMK-20261119-EXISTING");
        existing.setIdempotencyKey("key-1");
        existing.setRequestFingerprint(fingerprint);
        existing.setSubtotal(new BigDecimal("100.00"));
        existing.setDiscountAmount(new BigDecimal("0.00"));
        existing.setGrandTotal(new BigDecimal("100.00"));
        existing.setLocationId(1L);
        existing.setCashierUsername("admin");

        when(saleRepository.findByIdempotencyKey("key-1"))
                .thenReturn(Optional.of(existing));

        var response = service.checkout(request, "admin");

        assertEquals(456L, response.id());
        verify(saleRepository, never()).saveAndFlush(any());
        verifyNoInteractions(inventoryService);
    }

    @Test
    void reusingIdempotencyKeyWithDifferentRequestIsRejected() {
        PosSale existing = new PosSale();
        existing.setIdempotencyKey("key-1");
        existing.setRequestFingerprint("different-fingerprint");
        when(saleRepository.findByIdempotencyKey("key-1"))
                .thenReturn(Optional.of(existing));

        IllegalArgumentException exception = assertThrows(
                IllegalArgumentException.class,
                () -> service.checkout(validRequest(), "admin")
        );

        assertTrue(exception.getMessage().contains("different checkout details"));
        verifyNoInteractions(inventoryService);
    }

    @Test
    void checkoutAddsCoatingPricesToFramePriceAndPersistsCoatingBreakdown() {
        PosCheckoutRequest request = validRequest();
        PosSaleItemRequest item = request.getItems().get(0);
        item.setCoatings(List.of(
                Map.of("type", "Anti Reflective", "brand", "Crizal", "price", "250.00"),
                Map.of("type", "Blue Cut", "brand", "Essilor", "price", "100.00")
        ));
        request.getPayments().get(0).setAmount(new BigDecimal("450.00"));
        request.getPayments().get(0).setTenderedAmount(new BigDecimal("450.00"));

        var response = service.checkout(request, "admin");

        assertEquals("450.00", response.grandTotal().toPlainString());
        assertEquals("450.00", response.items().get(0).unitPrice().toPlainString());
        assertNotNull(response.items().get(0).prescription());
        assertEquals(2, ((List<?>) response.items().get(0).prescription().get("coatings")).size());
    }

    @Test
    void coatingChangesAreIncludedInCheckoutIdempotencyFingerprint() {
        PosCheckoutRequest original = validRequest();
        original.getItems().get(0).setCoatings(List.of(
                Map.of("type", "Anti Reflective", "brand", "Crizal", "price", "250.00")
        ));
        String originalFingerprint = ReflectionTestUtils.invokeMethod(
                service, "fingerprint", original, "admin"
        );

        PosCheckoutRequest changed = validRequest();
        changed.getItems().get(0).setCoatings(List.of(
                Map.of("type", "Anti Reflective", "brand", "Crizal", "price", "275.00")
        ));
        String changedFingerprint = ReflectionTestUtils.invokeMethod(
                service, "fingerprint", changed, "admin"
        );

        assertNotEquals(originalFingerprint, changedFingerprint);
    }

    @Test
    void reusingIdempotencyKeyWithDifferentPrescriptionIsRejected() {
        PosCheckoutRequest original = validRequest();
        PosSaleItemRequest originalItem = original.getItems().get(0);
        originalItem.setPrescriptionType("Single Vision");
        originalItem.setLensKind("eyeglasses");
        originalItem.setPrescription(Map.of(
                "mode", "manual",
                "right", Map.of("sph", "-1.00", "cyl", "", "axis", "", "add", ""),
                "left", Map.of("sph", "-1.00", "cyl", "", "axis", "", "add", "")
        ));
        String originalFingerprint = ReflectionTestUtils.invokeMethod(
                service, "fingerprint", original, "admin"
        );

        PosSale existing = new PosSale();
        existing.setIdempotencyKey("key-1");
        existing.setRequestFingerprint(originalFingerprint);
        when(saleRepository.findByIdempotencyKey("key-1")).thenReturn(Optional.of(existing));

        PosCheckoutRequest changed = validRequest();
        PosSaleItemRequest changedItem = changed.getItems().get(0);
        changedItem.setPrescriptionType("Single Vision");
        changedItem.setLensKind("eyeglasses");
        changedItem.setPrescription(Map.of(
                "mode", "manual",
                "right", Map.of("sph", "-2.00", "cyl", "", "axis", "", "add", ""),
                "left", Map.of("sph", "-2.00", "cyl", "", "axis", "", "add", "")
        ));

        IllegalArgumentException exception = assertThrows(
                IllegalArgumentException.class,
                () -> service.checkout(changed, "admin")
        );

        assertTrue(exception.getMessage().contains("different checkout details"));
        verifyNoInteractions(inventoryService);
    }

    @Test
    void reusingIdempotencyKeyWithDifferentShiftIsRejected() {
        PosCheckoutRequest originalRequest = validRequest();
        String originalFingerprint = ReflectionTestUtils.invokeMethod(
                service, "fingerprint", originalRequest, "admin"
        );

        PosSale existing = new PosSale();
        existing.setIdempotencyKey("key-1");
        existing.setRequestFingerprint(originalFingerprint);
        when(saleRepository.findByIdempotencyKey("key-1"))
                .thenReturn(Optional.of(existing));

        PosCheckoutRequest retryWithDifferentShift = validRequest();
        retryWithDifferentShift.setShiftId(100L);

        IllegalArgumentException exception = assertThrows(
                IllegalArgumentException.class,
                () -> service.checkout(retryWithDifferentShift, "admin")
        );

        assertTrue(exception.getMessage().contains("different checkout details"));
        verifyNoInteractions(inventoryService, locationRepository, shiftService);
    }

    @Test
    void reusingIdempotencyKeyFromAnotherCashierIsRejected() {
        PosCheckoutRequest request = validRequest();
        String originalFingerprint = ReflectionTestUtils.invokeMethod(
                service, "fingerprint", request, "admin"
        );

        PosSale existing = new PosSale();
        existing.setIdempotencyKey("key-1");
        existing.setRequestFingerprint(originalFingerprint);
        when(saleRepository.findByIdempotencyKey("key-1"))
                .thenReturn(Optional.of(existing));

        IllegalArgumentException exception = assertThrows(
                IllegalArgumentException.class,
                () -> service.checkout(request, "another.cashier")
        );

        assertTrue(exception.getMessage().contains("different checkout details"));
        verifyNoInteractions(inventoryService, locationRepository, shiftService);
    }

    @Test
    void partialPaymentRecordsRemainingCustomerBalance() {
        PosCheckoutRequest request = validRequest();
        request.setCustomerName("Test Customer");
        request.setCustomerPhone("9876543210");
        request.getPayments().get(0).setAmount(new BigDecimal("65.00"));
        request.getPayments().get(0).setTenderedAmount(new BigDecimal("65.00"));

        var response = service.checkout(request, "admin", "ADMIN");

        assertEquals("100.00", response.grandTotal().toPlainString());
        assertEquals("35.00", response.balanceDue().toPlainString());
        verify(saleRepository).saveAndFlush(any(PosSale.class));
    }

    @Test
    void partialPaymentRequiresCustomerMobileNumber() {
        PosCheckoutRequest request = validRequest();
        request.getPayments().get(0).setAmount(new BigDecimal("65.00"));
        request.getPayments().get(0).setTenderedAmount(new BigDecimal("65.00"));

        IllegalArgumentException exception = assertThrows(
                IllegalArgumentException.class,
                () -> service.checkout(request, "admin", "ADMIN")
        );

        assertTrue(exception.getMessage().contains("customer mobile number"));
        verify(saleRepository, never()).saveAndFlush(any());
        verifyNoInteractions(inventoryService);
    }

    @Test
    void paymentCannotExceedGrandTotal() {
        PosCheckoutRequest request = validRequest();
        request.getPayments().get(0).setAmount(new BigDecimal("101.00"));
        request.getPayments().get(0).setTenderedAmount(new BigDecimal("101.00"));

        IllegalArgumentException exception = assertThrows(
                IllegalArgumentException.class,
                () -> service.checkout(request, "admin", "ADMIN")
        );

        assertTrue(exception.getMessage().contains("cannot exceed"));
        verify(saleRepository, never()).saveAndFlush(any());
        verifyNoInteractions(inventoryService);
    }

    @Test
    void variantMustBelongToRequestedProduct() {
        Product anotherProduct = new Product();
        anotherProduct.setId(999L);
        variant.setProduct(anotherProduct);

        IllegalArgumentException exception = assertThrows(
                IllegalArgumentException.class,
                () -> service.checkout(validRequest(), "admin")
        );

        assertTrue(exception.getMessage().contains("does not belong"));
        verify(saleRepository, never()).saveAndFlush(any());
        verifyNoInteractions(inventoryService);
    }


    @Test
    void supportsSplitPaymentsAndCalculatesCashChange() {
        PosCheckoutRequest request = validRequest();
        request.setDiscountAmount(new BigDecimal("10.00"));
        request.setDiscountReason("Customer promotion");

        PosPaymentRequest cash = new PosPaymentRequest();
        cash.setPaymentMethod("CASH");
        cash.setAmount(new BigDecimal("40.00"));
        cash.setTenderedAmount(new BigDecimal("50.00"));

        PosPaymentRequest upi = new PosPaymentRequest();
        upi.setPaymentMethod("UPI");
        upi.setAmount(new BigDecimal("50.00"));
        upi.setTransactionReference("UPI-UTR-123456");
        request.setPayments(List.of(cash, upi));

        var response = service.checkout(request, "admin", "ADMIN");

        assertEquals("90.00", response.grandTotal().toPlainString());
        assertEquals(2, response.payments().size());
        assertEquals("10.00", response.payments().get(0).changeAmount().toPlainString());
        assertEquals("0.00", response.payments().get(1).changeAmount().toPlainString());
    }

    @Test
    void rejectsUpiPaymentWithoutTransactionReferenceBeforePersisting() {
        PosCheckoutRequest request = validRequest();
        PosPaymentRequest upi = new PosPaymentRequest();
        upi.setPaymentMethod("UPI");
        upi.setAmount(new BigDecimal("100.00"));
        request.setPayments(List.of(upi));

        IllegalArgumentException exception = assertThrows(
                IllegalArgumentException.class,
                () -> service.checkout(request, "admin", "ADMIN")
        );

        assertTrue(exception.getMessage().contains("transaction reference"));
        verify(saleRepository, never()).saveAndFlush(any());
        verifyNoInteractions(inventoryService);
    }

    @Test
    void rejectsDiscountGreaterThanSubtotalBeforePersisting() {
        PosCheckoutRequest request = validRequest();
        request.setDiscountAmount(new BigDecimal("101.00"));

        assertThrows(IllegalArgumentException.class,
                () -> service.checkout(request, "admin", "ADMIN"));

        verify(saleRepository, never()).saveAndFlush(any());
        verifyNoInteractions(inventoryService);
    }

    @Test
    void rejectsDuplicateVariantLines() {
        PosCheckoutRequest request = validRequest();
        PosSaleItemRequest duplicate = new PosSaleItemRequest();
        duplicate.setProductId(10L);
        duplicate.setVariantId(20L);
        duplicate.setQuantity(2);
        request.setItems(List.of(request.getItems().get(0), duplicate));

        assertThrows(IllegalArgumentException.class,
                () -> service.checkout(request, "admin"));

        verify(saleRepository, never()).saveAndFlush(any());
        verifyNoInteractions(inventoryService);
    }


    @Test
    void cashierCannotApplySaleDiscount() {
        PosCheckoutRequest request = validRequest();
        request.setDiscountAmount(new BigDecimal("10.00"));

        IllegalArgumentException exception = assertThrows(
                IllegalArgumentException.class,
                () -> service.checkout(request, "admin", "CASHIER")
        );

        assertTrue(exception.getMessage().contains("Only ADMIN or MANAGER"));
        verifyNoInteractions(saleRepository, locationRepository, shiftService, inventoryService);
    }

    @Test
    void cashierCanCompleteSaleWithoutDiscount() {
        var response = service.checkout(validRequest(), "admin", "CASHIER");
        assertEquals("100.00", response.grandTotal().toPlainString());
        verify(saleRepository).saveAndFlush(any(PosSale.class));
    }

    @Test
    void allowsFullWalletRedemptionWithoutPersistingZeroPaymentRows() {
        PosCheckoutRequest request = validRequest();
        request.setCustomerName("Test Customer");
        request.setCustomerPhone("9876543210");
        request.setWalletRedeemAmount(new BigDecimal("100.00"));
        request.setPayments(List.of());

        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(jdbc.queryForObject(anyString(), eq(BigDecimal.class), any()))
                .thenReturn(new BigDecimal("100.00"));
        ReflectionTestUtils.setField(service, "jdbcTemplate", jdbc);

        var response = service.checkout(request, "admin", "CASHIER");

        assertEquals("0.00", response.grandTotal().toPlainString());
        assertTrue(response.payments().isEmpty());
        verify(shiftService, never()).recordCashSale(any(), any(), anyString(), anyString(), any());
        verify(inventoryService).sellStockByAdmin(
                eq(1L), eq(20L), eq(1), eq("POS:key-1:20"), eq(7L),
                startsWith("POS sale "), eq("POS_SALE"), eq(123L)
        );
    }

    @Test
    void rejectsEmptyPaymentListWhenWalletDoesNotCoverTheBill() {
        PosCheckoutRequest request = validRequest();
        request.setPayments(List.of());

        IllegalArgumentException failure = assertThrows(
                IllegalArgumentException.class,
                () -> service.checkout(request, "admin", "CASHIER")
        );

        assertTrue(failure.getMessage().contains("At least one payment"));
        verify(saleRepository, never()).saveAndFlush(any());
        verifyNoInteractions(inventoryService);
    }

    @Test
    void rejectsEyeglassCheckoutWithoutPrescriptionType() {
        product.setCategory("Eyeglasses");
        PosCheckoutRequest request = validRequest();

        IllegalArgumentException failure = assertThrows(
                IllegalArgumentException.class,
                () -> service.checkout(request, "admin", "CASHIER")
        );

        assertTrue(failure.getMessage().contains("Frame Only"));
        verify(saleRepository, never()).saveAndFlush(any());
        verifyNoInteractions(inventoryService);
    }

    @Test
    void rejectsEyeglassManualPrescriptionWithoutCashierConfirmation() {
        product.setCategory("Eyeglasses");
        PosCheckoutRequest request = validRequest();
        PosSaleItemRequest item = request.getItems().get(0);
        item.setPrescriptionType("Single Vision");
        item.setLensKind("eyeglasses");
        item.setPrescription(Map.of(
                "mode", "manual",
                "sameForBothEyes", true,
                "hasCylinder", false,
                "needsAddition", false,
                "right", Map.of("sph", "-1.00"),
                "left", Map.of("sph", "-1.00")
        ));

        IllegalArgumentException failure = assertThrows(
                IllegalArgumentException.class,
                () -> service.checkout(request, "admin", "CASHIER")
        );

        assertTrue(failure.getMessage().contains("Confirm"));
        verify(saleRepository, never()).saveAndFlush(any());
        verifyNoInteractions(inventoryService);
    }

    @Test
    void rejectsContactLensQuantityThatDoesNotMatchPrescriptionBoxes() {
        product.setCategory("Contact Lenses");
        PosCheckoutRequest request = validRequest();
        PosSaleItemRequest item = request.getItems().get(0);
        item.setLensKind("contact");
        item.setPrescriptionType("Contact Lens");
        item.setPrescription(Map.of(
                "mode", "contact",
                "right", Map.of("sph", "-1.00", "cyl", "", "axis", "", "boxes", 2)
        ));

        IllegalArgumentException failure = assertThrows(
                IllegalArgumentException.class,
                () -> service.checkout(request, "admin", "CASHIER")
        );

        assertTrue(failure.getMessage().contains("quantity"));
        verify(saleRepository, never()).saveAndFlush(any());
        verifyNoInteractions(inventoryService);
    }

    @Test
    void rejectsManualEyeglassPrescriptionMissingSphere() {
        product.setCategory("Eyeglasses");
        PosCheckoutRequest request = validRequest();
        PosSaleItemRequest item = request.getItems().get(0);
        item.setPrescriptionType("Single Vision");
        item.setLensKind("eyeglasses");
        item.setPrescription(Map.of(
                "mode", "manual",
                "sameForBothEyes", true,
                "hasCylinder", false,
                "needsAddition", false,
                "confirmedByCashier", true,
                "right", Map.of(),
                "left", Map.of()
        ));

        IllegalArgumentException failure = assertThrows(
                IllegalArgumentException.class,
                () -> service.checkout(request, "admin", "CASHIER")
        );

        assertTrue(failure.getMessage().contains("SPH"));
        verify(saleRepository, never()).saveAndFlush(any());
        verifyNoInteractions(inventoryService);
    }

    @Test
    void acceptsConfirmedManualEyeglassPrescription() {
        product.setCategory("Eyeglasses");
        PosCheckoutRequest request = validRequest();
        PosSaleItemRequest item = request.getItems().get(0);
        item.setPrescriptionType("Single Vision");
        item.setLensKind("eyeglasses");
        item.setPrescription(Map.of(
                "mode", "manual",
                "sameForBothEyes", true,
                "hasCylinder", false,
                "needsAddition", false,
                "confirmedByCashier", true,
                "right", Map.of("sph", "-1.00"),
                "left", Map.of("sph", "-1.00")
        ));

        var response = service.checkout(request, "admin", "CASHIER");

        assertEquals("100.00", response.grandTotal().toPlainString());
        verify(saleRepository).saveAndFlush(any(PosSale.class));
    }

    @Test
    void acceptsFrameOnlyEyeglassSaleWithoutPrescription() {
        product.setCategory("Eyeglasses");
        PosCheckoutRequest request = validRequest();
        PosSaleItemRequest item = request.getItems().get(0);
        item.setPrescriptionType("Frame Only");
        item.setLensKind("eyeglasses");

        var response = service.checkout(request, "admin", "CASHIER");

        assertEquals("100.00", response.grandTotal().toPlainString());
        verify(saleRepository).saveAndFlush(any(PosSale.class));
    }

    private PosCheckoutRequest validRequest() {
        PosCheckoutRequest request = new PosCheckoutRequest();
        request.setLocationId(1L);
        request.setShiftId(99L);
        request.setIdempotencyKey("key-1");
        request.setDiscountAmount(new BigDecimal("0.00"));

        PosSaleItemRequest item = new PosSaleItemRequest();
        item.setProductId(10L);
        item.setVariantId(20L);
        item.setQuantity(1);
        request.setItems(List.of(item));

        PosPaymentRequest payment = new PosPaymentRequest();
        payment.setPaymentMethod("CASH");
        payment.setAmount(new BigDecimal("100.00"));
        payment.setTenderedAmount(new BigDecimal("120.00"));
        request.setPayments(List.of(payment));
        return request;
    }
    @Test
    void checkoutUsesFinancialYearInvoiceNumberAllocatorWhenConfigured() {
        PosInvoiceNumberService allocator = mock(PosInvoiceNumberService.class);
        when(allocator.nextInvoiceNumber()).thenReturn("NMK/2026-27/000001");
        ReflectionTestUtils.setField(service, "invoiceNumberService", allocator);

        var response = service.checkout(validRequest(), "admin");

        assertEquals("NMK/2026-27/000001", response.invoiceNumber());
        verify(allocator).nextInvoiceNumber();
    }


}
