package nmk_backend.service;

import nmk_backend.dto.CreateOrderRequest;
import nmk_backend.dto.OrderItemRequest;
import nmk_backend.dto.PosCheckoutRequest;
import nmk_backend.dto.PosPaymentRequest;
import nmk_backend.dto.PosRegisterCreateRequest;
import nmk_backend.dto.PosShiftOpenRequest;
import nmk_backend.dto.PosSaleItemRequest;
import nmk_backend.entity.*;
import nmk_backend.exception.InsufficientStockException;
import nmk_backend.exception.InventoryConflictException;
import nmk_backend.repository.*;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
@ActiveProfiles("mysql-test")
@TestPropertySource(properties = "inventory.checkout.location-code=SHARED-CHANNEL-CONCURRENCY")
class InventoryMySqlConcurrencyTest {

    @Autowired
    private InventoryService inventoryService;

    @Autowired
    private OrderService orderService;

    @Autowired
    private PosCheckoutService posCheckoutService;

    @Autowired
    private PosShiftService posShiftService;

    @Autowired
    private AdminRepository adminRepository;

    @Autowired
    private PosSaleRepository posSaleRepository;

    @Autowired
    private OrderRepository orderRepository;

    @Autowired
    private ProductRepository productRepository;

    @Autowired
    private ProductVariantRepository variantRepository;

    @Autowired
    private InventoryLocationRepository locationRepository;

    @Autowired
    private InventoryBalanceRepository balanceRepository;

    @Autowired
    private StockMovementRepository movementRepository;

    @Autowired
    private PlatformTransactionManager transactionManager;

    private record InventoryIds(
            Long locationId,
            Long variantId,
            Long productId
    ) {}

    @Test
    void concurrentDuplicateRequestsCreateOnlyOneMovement() throws Exception {
        InventoryIds ids = createInventory(0);

        String key = "CONCURRENT-" + UUID.randomUUID();

        List<Boolean> results = runConcurrently(
                () -> {
                    inventoryService.receiveStockWithCost(
                            ids.locationId(), ids.variantId(),
                            5, key, null, "Concurrent duplicate test"
                    , new java.math.BigDecimal("10.0000"));
                    return true;
                },
                () -> {
                    inventoryService.receiveStockWithCost(
                            ids.locationId(), ids.variantId(),
                            5, key, null, "Concurrent duplicate test"
                    , new java.math.BigDecimal("10.0000"));
                    return true;
                }
        );

        assertEquals(List.of(true, true), results);

        TransactionTemplate transaction =
                new TransactionTemplate(transactionManager);

        transaction.execute(status -> {
            InventoryBalance balance = balanceRepository
                    .findByLocationIdAndVariantId(
                            ids.locationId(), ids.variantId()
                    )
                    .orElseThrow();

            assertEquals(5, balance.getOnHandQuantity());
            assertEquals(0, balance.getReservedQuantity());

            List<StockMovement> movements =
                    movementRepository
                            .findByLocationIdAndVariantIdOrderByCreatedAtDesc(
                                    ids.locationId(), ids.variantId()
                            );

            assertEquals(1, movements.size());
            assertEquals(key, movements.get(0).getIdempotencyKey());

            return null;
        });
    }

    @Test
    void concurrentFirstReceiptsCreateOneBalanceAndPreserveBothMovements() throws Exception {
        InventoryIds ids = createInventory(0);
        TransactionTemplate transaction = new TransactionTemplate(transactionManager);
        transaction.execute(status -> {
            InventoryBalance balance = balanceRepository
                    .findByLocationIdAndVariantId(ids.locationId(), ids.variantId())
                    .orElseThrow();
            balanceRepository.delete(balance);
            balanceRepository.flush();
            return null;
        });

        String key1 = "FIRST-RECEIPT-A-" + UUID.randomUUID();
        String key2 = "FIRST-RECEIPT-B-" + UUID.randomUUID();

        List<Boolean> results = runConcurrently(
                () -> {
                    inventoryService.receiveStockWithCost(
                            ids.locationId(), ids.variantId(), 3,
                            key1, null, "Concurrent first receipt A"
                    , new java.math.BigDecimal("10.0000"));
                    return true;
                },
                () -> {
                    inventoryService.receiveStockWithCost(
                            ids.locationId(), ids.variantId(), 4,
                            key2, null, "Concurrent first receipt B"
                    , new java.math.BigDecimal("10.0000"));
                    return true;
                }
        );

        assertEquals(List.of(true, true), results);
        transaction.execute(status -> {
            InventoryBalance balance = balanceRepository
                    .findByLocationIdAndVariantId(ids.locationId(), ids.variantId())
                    .orElseThrow();
            assertEquals(7, balance.getOnHandQuantity());
            assertEquals(0, balance.getReservedQuantity());

            List<StockMovement> movements = movementRepository
                    .findByLocationIdAndVariantIdOrderByCreatedAtDesc(
                            ids.locationId(), ids.variantId()
                    );
            assertEquals(2, movements.size());
            assertTrue(movements.stream().anyMatch(m -> key1.equals(m.getIdempotencyKey())));
            assertTrue(movements.stream().anyMatch(m -> key2.equals(m.getIdempotencyKey())));
            assertEquals(1, balanceRepository.findByLocationId(ids.locationId()).stream()
                    .filter(row -> row.getVariant().getId().equals(ids.variantId()))
                    .count());
            return null;
        });
    }

    @Test
    void concurrentReservationsCannotOversellStock() throws Exception {
        InventoryIds ids = createInventory(5);

        String key1 = "RESERVE-A-" + UUID.randomUUID();
        String key2 = "RESERVE-B-" + UUID.randomUUID();

        List<Boolean> results = runConcurrently(
                () -> reserveAndReport(
                        ids, key1
                ),
                () -> reserveAndReport(
                        ids, key2
                )
        );

        assertEquals(1, results.stream().filter(Boolean::booleanValue).count());
        assertEquals(1, results.stream().filter(result -> !result).count());

        TransactionTemplate transaction =
                new TransactionTemplate(transactionManager);

        transaction.execute(status -> {
            InventoryBalance balance = balanceRepository
                    .findByLocationIdAndVariantId(
                            ids.locationId(), ids.variantId()
                    )
                    .orElseThrow();

            assertEquals(5, balance.getOnHandQuantity());
            assertEquals(4, balance.getReservedQuantity());
            assertEquals(1, balance.getAvailableQuantity());

            List<StockMovement> movements =
                    movementRepository
                            .findByLocationIdAndVariantIdOrderByCreatedAtDesc(
                                    ids.locationId(), ids.variantId()
                            );

            assertEquals(1, movements.size());
            assertEquals("RESERVATION", movements.get(0).getMovementType());

            return null;
        });
    }

    @Test
    void concurrentOnlineReservationAndPosSaleCannotConsumeTheSameLastUnit() throws Exception {
        InventoryIds ids = createInventory(1);

        String reservationKey = "ONLINE-VS-POS-RESERVE-" + UUID.randomUUID();
        String saleKey = "ONLINE-VS-POS-SALE-" + UUID.randomUUID();

        List<Boolean> outcomes = runConcurrently(
                () -> attemptOnlineReservation(ids, reservationKey),
                () -> attemptPosSale(ids, saleKey)
        );

        assertEquals(1, outcomes.stream().filter(Boolean::booleanValue).count(),
                "Exactly one channel may claim the only available unit");
        assertEquals(1, outcomes.stream().filter(result -> !result).count(),
                "The competing channel must be rejected for insufficient stock");

        TransactionTemplate transaction = new TransactionTemplate(transactionManager);
        transaction.execute(status -> {
            InventoryBalance balance = balanceRepository
                    .findByLocationIdAndVariantId(ids.locationId(), ids.variantId())
                    .orElseThrow();

            assertTrue(
                    (balance.getOnHandQuantity() == 1 && balance.getReservedQuantity() == 1)
                            || (balance.getOnHandQuantity() == 0 && balance.getReservedQuantity() == 0),
                    "Final inventory must reflect exactly one successful channel operation"
            );

            List<StockMovement> movements = movementRepository
                    .findByLocationIdAndVariantIdOrderByCreatedAtDesc(
                            ids.locationId(), ids.variantId()
                    );
            assertEquals(1, movements.size(),
                    "Only the winning channel may create a stock movement");
            assertTrue(
                    "RESERVATION".equals(movements.get(0).getMovementType())
                            || "SALE".equals(movements.get(0).getMovementType()),
                    "Movement must belong to the winning online reservation or POS sale"
            );
            return null;
        });
    }

    private boolean attemptOnlineReservation(InventoryIds ids, String key) {
        try {
            inventoryService.reserveStock(
                    ids.locationId(), ids.variantId(), 1, key, null,
                    "Concurrent online checkout reservation"
            );
            return true;
        } catch (InsufficientStockException exception) {
            return false;
        }
    }

    private boolean attemptPosSale(InventoryIds ids, String key) {
        try {
            inventoryService.sellStock(
                    ids.locationId(), ids.variantId(), 1, key, null,
                    "Concurrent in-store POS sale", "POS_SALE", 123L
            );
            return true;
        } catch (InsufficientStockException exception) {
            return false;
        }
    }

    @Test
    void concurrentSameOnlineCheckoutKeyCreatesOneOrderAndOneReservation() throws Exception {
        InventoryIds ids = createInventoryAtCheckoutLocation(5);
        String key = "ONLINE-IDEMPOTENCY-" + UUID.randomUUID();

        CreateOrderRequest request = new CreateOrderRequest();
        request.setCheckoutIdempotencyKey(key);
        request.setCustomerName("Idempotent Customer");
        request.setPhone("9876543210");
        request.setAddress("1 Test Road");
        request.setCity("Chennai");
        request.setState("Tamil Nadu");
        request.setPincode("600001");

        OrderItemRequest item = new OrderItemRequest();
        item.setProductId(ids.productId());
        item.setVariantId(ids.variantId());
        item.setQuantity(1);
        request.setItems(List.of(item));

        List<Order> results = runConcurrently(
                () -> orderService.createPendingOrder(request),
                () -> orderService.createPendingOrder(request)
        );

        assertEquals(results.get(0).getId(), results.get(1).getId(),
                "Both identical requests must return the same order");

        TransactionTemplate transaction = new TransactionTemplate(transactionManager);
        transaction.execute(status -> {
            Order saved = orderRepository.findByCheckoutIdempotencyKey(key).orElseThrow();
            assertEquals(results.get(0).getId(), saved.getId());

            InventoryBalance balance = balanceRepository
                    .findByLocationIdAndVariantId(ids.locationId(), ids.variantId())
                    .orElseThrow();
            assertEquals(5, balance.getOnHandQuantity());
            assertEquals(1, balance.getReservedQuantity());
            assertEquals(4, balance.getAvailableQuantity());

            long reservationMovements = movementRepository
                    .findByLocationIdAndVariantIdOrderByCreatedAtDesc(ids.locationId(), ids.variantId())
                    .stream()
                    .filter(movement -> "RESERVATION".equals(movement.getMovementType()))
                    .count();
            assertEquals(1, reservationMovements,
                    "A repeated checkout key must not reserve the same quantity twice");
            return null;
        });
    }

    @Test
    void actualOnlineCheckoutAndPosCheckoutCannotSellTheSameLastUnit() throws Exception {
        String suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        String cashierUsername = "shared-stock-" + suffix;

        InventoryLocation location = getOrCreateCheckoutLocation();

        Admin cashier = new Admin();
        cashier.setUsername(cashierUsername);
        cashier.setPassword("mysql-test-only-password");
        cashier.setAssignedLocations(java.util.Set.of(location));
        adminRepository.saveAndFlush(cashier);

        Product product = new Product();
        product.setName("Shared channel race " + suffix);
        product.setCategory("Sunglasses");
        product.setPrice(new BigDecimal("999.00"));
        product.setStockQuantity(0);
        product.setActive(true);
        product = productRepository.saveAndFlush(product);

        ProductVariant variant = new ProductVariant();
        variant.setProduct(product);
        variant.setSku("SHARED-" + suffix);
        variant.setVariantName("One available unit");
        variant.setAttributes(java.util.Map.of("color", "Black"));
        variant.setActive(true);
        variant = variantRepository.saveAndFlush(variant);

        InventoryBalance balance = new InventoryBalance();
        balance.setLocation(location);
        balance.setVariant(variant);
        balance.setOnHandQuantity(1);
        balance.setAverageUnitCost(new BigDecimal("10.0000"));
        balance.setCostInitialized(true);
        balance.setReservedQuantity(0);
        balance.setReorderLevel(0);
        balanceRepository.saveAndFlush(balance);
        final Long sharedLocationId = location.getId();
        final Long sharedVariantId = variant.getId();

        var register = posShiftService.createRegister(
                new PosRegisterCreateRequest(location.getId(), "REG-" + suffix, "Shared stock test register")
        );
        Long shiftId = posShiftService.openShift(
                new PosShiftOpenRequest(register.id(), new BigDecimal("100.00"), "SHIFT-" + suffix),
                cashierUsername
        ).id();

        CreateOrderRequest onlineRequest = new CreateOrderRequest();
        onlineRequest.setCheckoutIdempotencyKey("checkout-" + UUID.randomUUID());
        onlineRequest.setCustomerName("Shared Online " + suffix);
        onlineRequest.setPhone("9876543210");
        onlineRequest.setAddress("1 Test Road");
        onlineRequest.setCity("Chennai");
        onlineRequest.setState("Tamil Nadu");
        onlineRequest.setPincode("600001");
        OrderItemRequest onlineItem = new OrderItemRequest();
        onlineItem.setProductId(product.getId());
        onlineItem.setVariantId(variant.getId());
        onlineItem.setQuantity(1);
        onlineRequest.setItems(List.of(onlineItem));

        String posKey = "POS-SHARED-" + suffix;
        PosCheckoutRequest posRequest = new PosCheckoutRequest();
        posRequest.setLocationId(location.getId());
        posRequest.setShiftId(shiftId);
        posRequest.setIdempotencyKey(posKey);
        posRequest.setDiscountAmount(new BigDecimal("0.00"));
        PosSaleItemRequest posItem = new PosSaleItemRequest();
        posItem.setProductId(product.getId());
        posItem.setVariantId(variant.getId());
        posItem.setQuantity(1);
        posRequest.setItems(List.of(posItem));
        PosPaymentRequest payment = new PosPaymentRequest();
        payment.setPaymentMethod("CASH");
        payment.setAmount(new BigDecimal("999.00"));
        payment.setTenderedAmount(new BigDecimal("999.00"));
        posRequest.setPayments(List.of(payment));

        List<Boolean> outcomes = runConcurrently(
                () -> {
                    try {
                        orderService.createPendingOrder(onlineRequest);
                        return true;
                    } catch (InsufficientStockException rejected) {
                        return false;
                    }
                },
                () -> {
                    try {
                        posCheckoutService.checkout(posRequest, cashierUsername, "CASHIER");
                        return true;
                    } catch (InsufficientStockException rejected) {
                        return false;
                    }
                }
        );

        assertEquals(1, outcomes.stream().filter(Boolean::booleanValue).count(),
                "Exactly one real checkout channel must claim the only available unit");
        assertEquals(1, outcomes.stream().filter(result -> !result).count(),
                "The losing channel must be rejected for insufficient stock");

        TransactionTemplate transaction = new TransactionTemplate(transactionManager);
        transaction.execute(status -> {
            InventoryBalance finalBalance = balanceRepository
                    .findByLocationIdAndVariantId(sharedLocationId, sharedVariantId)
                    .orElseThrow();
            assertTrue(
                    (finalBalance.getOnHandQuantity() == 1 && finalBalance.getReservedQuantity() == 1)
                            || (finalBalance.getOnHandQuantity() == 0 && finalBalance.getReservedQuantity() == 0)
            );
            assertEquals(1, movementRepository
                    .findByLocationIdAndVariantIdOrderByCreatedAtDesc(sharedLocationId, sharedVariantId).size(),
                    "Only the winning checkout may write a stock movement");

            long onlineOrders = orderRepository.findAll().stream()
                    .filter(order -> ("Shared Online " + suffix).equals(order.getCustomerName()))
                    .count();
            long posSales = posSaleRepository.findByIdempotencyKey(posKey).stream().count();
            assertEquals(1L, onlineOrders + posSales,
                    "Exactly one source transaction must commit");
            return null;
        });
    }

    @Test
    void orderCannotConsumeOrReleaseAnotherOrdersReservedStock() {
        InventoryIds ids = createInventory(5);
        long ownerOrderId = 81001L;
        long unrelatedOrderId = 81002L;

        inventoryService.reserveStock(
                ids.locationId(), ids.variantId(), 2,
                "ORDER-OWNER-RESERVE-" + UUID.randomUUID(), null,
                "Reservation owned by first order", "ORDER", ownerOrderId
        );

        assertThrows(InventoryConflictException.class, () ->
                inventoryService.consumeReservation(
                        ids.locationId(), ids.variantId(), 2,
                        "ORDER-OTHER-CONSUME-" + UUID.randomUUID(), null,
                        "Incorrect order payment conversion", "ORDER", unrelatedOrderId
                )
        );
        assertThrows(InventoryConflictException.class, () ->
                inventoryService.releaseReservation(
                        ids.locationId(), ids.variantId(), 2,
                        "ORDER-OTHER-RELEASE-" + UUID.randomUUID(), null,
                        "Incorrect order cancellation", "ORDER", unrelatedOrderId
                )
        );

        // The actual owner can partially consume and release only its own remaining units.
        inventoryService.consumeReservation(
                ids.locationId(), ids.variantId(), 1,
                "ORDER-OWNER-CONSUME-" + UUID.randomUUID(), null,
                "Owner payment conversion", "ORDER", ownerOrderId
        );
        inventoryService.releaseReservation(
                ids.locationId(), ids.variantId(), 1,
                "ORDER-OWNER-RELEASE-" + UUID.randomUUID(), null,
                "Owner cancellation of remaining unit", "ORDER", ownerOrderId
        );

        TransactionTemplate transaction = new TransactionTemplate(transactionManager);
        transaction.execute(status -> {
            InventoryBalance balance = balanceRepository
                    .findByLocationIdAndVariantId(ids.locationId(), ids.variantId())
                    .orElseThrow();
            assertEquals(4, balance.getOnHandQuantity());
            assertEquals(0, balance.getReservedQuantity());
            assertEquals(4, balance.getAvailableQuantity());

            List<StockMovement> movements = movementRepository
                    .findByLocationIdAndVariantIdOrderByCreatedAtDesc(ids.locationId(), ids.variantId());
            assertEquals(3, movements.size(),
                    "Rejected cross-order attempts must not create stock movements");
            assertEquals(1, movements.stream()
                    .filter(m -> "CONSUMPTION".equals(m.getMovementType())).count());
            assertEquals(1, movements.stream()
                    .filter(m -> "RELEASE".equals(m.getMovementType())).count());
            assertTrue(movements.stream().allMatch(m ->
                    Long.valueOf(ownerOrderId).equals(m.getReferenceId())));
            return null;
        });
    }

    @Test
    void reservationCanBeReleasedAfterProductIsDeactivated() {
        InventoryIds ids = createInventory(5);

        String reserveKey = "MYSQL-RESERVE-" + UUID.randomUUID();
        String releaseKey = "MYSQL-RELEASE-" + UUID.randomUUID();

        inventoryService.reserveStock(
                ids.locationId(),
                ids.variantId(),
                3,
                reserveKey,
                null,
                "Reserve before product deactivation"
        );

        TransactionTemplate transaction =
                new TransactionTemplate(transactionManager);

        transaction.execute(status -> {
            Product product = productRepository
                    .findById(ids.productId())
                    .orElseThrow();

            product.setActive(false);
            productRepository.saveAndFlush(product);
            return null;
        });

        assertDoesNotThrow(() ->
                inventoryService.releaseReservation(
                        ids.locationId(),
                        ids.variantId(),
                        3,
                        releaseKey,
                        null,
                        "Release after product deactivation"
                )
        );

        transaction.execute(status -> {
            InventoryBalance balance = balanceRepository
                    .findByLocationIdAndVariantId(
                            ids.locationId(), ids.variantId()
                    )
                    .orElseThrow();

            assertEquals(5, balance.getOnHandQuantity());
            assertEquals(0, balance.getReservedQuantity());
            assertEquals(5, balance.getAvailableQuantity());

            List<StockMovement> movements =
                    movementRepository
                            .findByLocationIdAndVariantIdOrderByCreatedAtDesc(
                                    ids.locationId(), ids.variantId()
                            );

            assertEquals(2, movements.size());
            assertTrue(movements.stream().anyMatch(
                    movement -> "RESERVATION".equals(
                            movement.getMovementType()
                    )
            ));
            assertTrue(movements.stream().anyMatch(
                    movement -> "RELEASE".equals(
                            movement.getMovementType()
                    )
            ));

            return null;
        });
    }

    @Test
    void reservationCanBeConsumedAfterVariantIsDeactivated() {
        InventoryIds ids = createInventory(5);

        String reserveKey = "MYSQL-RESERVE-" + UUID.randomUUID();
        String consumeKey = "MYSQL-CONSUME-" + UUID.randomUUID();

        inventoryService.reserveStock(
                ids.locationId(),
                ids.variantId(),
                3,
                reserveKey,
                null,
                "Reserve before variant deactivation"
        );

        TransactionTemplate transaction =
                new TransactionTemplate(transactionManager);

        transaction.execute(status -> {
            ProductVariant variant = variantRepository
                    .findById(ids.variantId())
                    .orElseThrow();

            variant.setActive(false);
            variantRepository.saveAndFlush(variant);
            return null;
        });

        assertDoesNotThrow(() ->
                inventoryService.consumeReservation(
                        ids.locationId(),
                        ids.variantId(),
                        3,
                        consumeKey,
                        null,
                        "Consume after variant deactivation"
                )
        );

        transaction.execute(status -> {
            InventoryBalance balance = balanceRepository
                    .findByLocationIdAndVariantId(
                            ids.locationId(), ids.variantId()
                    )
                    .orElseThrow();

            assertEquals(2, balance.getOnHandQuantity());
            assertEquals(0, balance.getReservedQuantity());
            assertEquals(2, balance.getAvailableQuantity());

            List<StockMovement> movements =
                    movementRepository
                            .findByLocationIdAndVariantIdOrderByCreatedAtDesc(
                                    ids.locationId(), ids.variantId()
                            );

            assertEquals(2, movements.size());
            assertTrue(movements.stream().anyMatch(
                    movement -> "RESERVATION".equals(
                            movement.getMovementType()
                    )
            ));
            assertTrue(movements.stream().anyMatch(
                    movement -> "CONSUMPTION".equals(
                            movement.getMovementType()
                    )
            ));

            return null;
        });
    }


    private boolean reserveAndReport(
            InventoryIds ids,
            String key
    ) {
        try {
            inventoryService.reserveStock(
                    ids.locationId(),
                    ids.variantId(),
                    4,
                    key,
                    null,
                    "Concurrent overselling test"
            );
            return true;
        } catch (InsufficientStockException exception) {
            return false;
        }
    }

    private InventoryLocation getOrCreateCheckoutLocation() {
        return locationRepository.findByCode("SHARED-CHANNEL-CONCURRENCY")
                .orElseGet(() -> {
                    InventoryLocation location = new InventoryLocation();
                    location.setCode("SHARED-CHANNEL-CONCURRENCY");
                    location.setName("Shared Channel Concurrency Test");
                    location.setActive(true);
                    return locationRepository.saveAndFlush(location);
                });
    }

    private InventoryIds createInventoryAtCheckoutLocation(int initialStock) {
        TransactionTemplate transaction = new TransactionTemplate(transactionManager);
        return transaction.execute(status -> {
            String unique = UUID.randomUUID().toString();

            Product product = new Product();
            product.setName("Online idempotency test " + unique);
            product.setCategory("Sunglasses");
            product.setPrice(new BigDecimal("999.00"));
            product.setStockQuantity(0);
            product.setActive(true);
            product = productRepository.saveAndFlush(product);

            ProductVariant variant = new ProductVariant();
            variant.setProduct(product);
            variant.setSku("ONLINE-IDEMPOTENCY-" + unique);
            variant.setVariantName("Online idempotency variant");
            variant.setAttributes(java.util.Map.of("color", "Black"));
            variant.setActive(true);
            variant = variantRepository.saveAndFlush(variant);

            InventoryLocation location = getOrCreateCheckoutLocation();
            InventoryBalance balance = new InventoryBalance();
            balance.setLocation(location);
            balance.setVariant(variant);
            balance.setOnHandQuantity(initialStock);
            balance.setAverageUnitCost(new BigDecimal("10.0000"));
            balance.setCostInitialized(true);
            balance.setReservedQuantity(0);
            balance.setReorderLevel(0);
            balanceRepository.saveAndFlush(balance);

            return new InventoryIds(location.getId(), variant.getId(), product.getId());
        });
    }

    private InventoryIds createInventory(int initialStock) {
        TransactionTemplate transaction =
                new TransactionTemplate(transactionManager);

        return transaction.execute(status -> {
            String unique = UUID.randomUUID().toString();

            Product product = new Product();
            product.setName("Concurrency Test " + unique);
            product.setPrice(new BigDecimal("999.00"));
            product.setStockQuantity(0);
            product.setActive(true);
            product = productRepository.saveAndFlush(product);

            ProductVariant variant = new ProductVariant();
            variant.setProduct(product);
            variant.setSku("CONC-" + unique);
            variant.setVariantName("Concurrency Test Variant");
            variant.setAttributes(java.util.Map.of("color", "Black"));
            variant.setActive(true);
            variant = variantRepository.saveAndFlush(variant);

            InventoryLocation location = new InventoryLocation();
            location.setCode("C-" + unique);
            location.setName("Concurrency Test Location");
            location.setActive(true);
            location = locationRepository.saveAndFlush(location);

            InventoryBalance balance = new InventoryBalance();
            balance.setLocation(location);
            balance.setVariant(variant);
            balance.setOnHandQuantity(initialStock);
            balance.setAverageUnitCost(new BigDecimal("10.0000"));
            balance.setCostInitialized(true);
            balance.setReservedQuantity(0);
            balance.setReorderLevel(0);
            balanceRepository.saveAndFlush(balance);

            return new InventoryIds(
                    location.getId(),
                    variant.getId(),
                    product.getId()
            );
        });
    }

    private <T> List<T> runConcurrently(
            Callable<T> first,
            Callable<T> second
    ) throws Exception {

        ExecutorService executor = Executors.newFixedThreadPool(2);

        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);

        try {
            Future<T> firstResult = executor.submit(() -> {
                ready.countDown();

                if (!start.await(15, TimeUnit.SECONDS)) {
                    throw new TimeoutException("Start signal timed out");
                }

                return first.call();
            });

            Future<T> secondResult = executor.submit(() -> {
                ready.countDown();

                if (!start.await(15, TimeUnit.SECONDS)) {
                    throw new TimeoutException("Start signal timed out");
                }

                return second.call();
            });

            assertTrue(
                    ready.await(15, TimeUnit.SECONDS),
                    "Worker threads did not become ready"
            );

            start.countDown();

            return List.of(
                    firstResult.get(30, TimeUnit.SECONDS),
                    secondResult.get(30, TimeUnit.SECONDS)
            );

        } finally {
            start.countDown();
            executor.shutdownNow();
        }
    }
}