package nmk_backend.service;

import nmk_backend.dto.*;
import nmk_backend.entity.*;
import nmk_backend.repository.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.jdbc.core.JdbcTemplate;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
@ActiveProfiles("mysql-test")
class ProcurementMySqlIntegrationTest {
    @Autowired private ProcurementService procurement;
    @Autowired private AdminRepository admins;
    @Autowired private InventoryLocationRepository locations;
    @Autowired private ProductRepository products;
    @Autowired private ProductVariantRepository variants;
    @Autowired private InventoryBalanceRepository balances;
    @Autowired private SupplierRepository suppliers;
    @Autowired private DirectGoodsReceiptService directGoodsReceipts;
    @Autowired private DirectSupplierReturnService directSupplierReturns;
    @Autowired private JdbcTemplate jdbcTemplate;

    @Test
    void supplierNameUniqueConstraintIsCaseInsensitiveOnMySql() {
        String suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 10);
        Supplier first = new Supplier();
        first.setName("Optical Supplier " + suffix);
        first.setPhone("9876543210");
        suppliers.saveAndFlush(first);

        Supplier caseVariant = new Supplier();
        caseVariant.setName("OPTICAL SUPPLIER " + suffix);
        caseVariant.setPhone("9876543211");
        assertThrows(org.springframework.dao.DataIntegrityViolationException.class,
                () -> suppliers.saveAndFlush(caseVariant));
    }

    @Test
    void supplierCanBeCreatedWithOnlyNameAndMobileOnMySql() {
        String suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 10);
        SupplierResponse response = procurement.createSupplier(
                new SupplierCreateRequest(
                        "Minimal Supplier " + suffix,
                        null,
                        "9876543210",
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null
                )
        );

        Supplier saved = suppliers.findById(response.id()).orElseThrow();
        assertEquals("Minimal Supplier " + suffix, saved.getName());
        assertEquals("9876543210", saved.getPhone());
        assertNull(saved.getContactName());
        assertNull(saved.getEmail());
        assertNull(saved.getAddress());
        assertNull(saved.getGstin());
        assertNull(saved.getPaymentTerms());
        assertNull(saved.getBankName());
        assertNull(saved.getBankAccountName());
        assertNull(saved.getBankAccountNumber());
        assertNull(saved.getBankIfsc());
        assertNull(saved.getNotes());
    }

    @Test
    void purchaseOrderReceiptSupplierReturnAndRetriesStayConsistentOnMySql() {
        String suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        String username = "mysql-procurement-" + suffix;

        Admin manager = new Admin();
        manager.setUsername(username);
        manager.setPassword("test-only-password");
        admins.saveAndFlush(manager);

        InventoryLocation location = new InventoryLocation();
        location.setCode("PR-" + suffix);
        location.setName("MySQL Procurement " + suffix);
        location.setActive(true);
        location = locations.saveAndFlush(location);

        Product product = new Product();
        product.setName("MySQL Procurement Frame " + suffix);
        product.setPrice(new BigDecimal("100.00"));
        product.setStockQuantity(0);
        product.setActive(true);
        product = products.saveAndFlush(product);

        ProductVariant variant = new ProductVariant();
        variant.setProduct(product);
        variant.setSku("PR-" + suffix);
        variant.setVariantName("Black");
        variant.setAttributes(Map.of("color", "Black"));
        variant.setActive(true);
        variant = variants.saveAndFlush(variant);

        SupplierResponse supplier = procurement.createSupplier(
                new SupplierCreateRequest("Supplier " + suffix, "Contact", "9876543210", null, "Test address")
        );
        PurchaseOrderCreateRequest create = new PurchaseOrderCreateRequest(
                supplier.id(), location.getId(), "MySQL procurement lifecycle",
                List.of(new PurchaseOrderItemRequest(variant.getId(), 5, new BigDecimal("35.00"))),
                "MYSQL-PO-" + suffix
        );
        PurchaseOrderResponse draft = procurement.createPurchaseOrder(create, username);
        assertEquals("DRAFT", draft.status());
        assertEquals(new BigDecimal("175.00"), draft.subtotal());
        assertTrue(balances.findByLocationIdAndVariantId(location.getId(), variant.getId()).isEmpty(),
                "Creating a purchase order must not increase stock");

        PurchaseOrderResponse ordered = procurement.submitPurchaseOrder(draft.id());
        PurchaseOrderResponse submitReplay = procurement.submitPurchaseOrder(draft.id());
        assertEquals("ORDERED", ordered.status());
        assertEquals(ordered.id(), submitReplay.id());

        Long lineId = ordered.items().get(0).id();
        GoodsReceiptRequest firstReceiptRequest = new GoodsReceiptRequest(
                "First partial delivery checked", "MYSQL-GR-1-" + suffix,
                List.of(new GoodsReceiptItemRequest(lineId, 4))
        );
        GoodsReceiptResponse firstReceipt = procurement.receiveGoods(draft.id(), firstReceiptRequest, username);
        GoodsReceiptResponse firstReceiptReplay = procurement.receiveGoods(draft.id(), firstReceiptRequest, username);
        assertEquals(firstReceipt.id(), firstReceiptReplay.id());
        String otherUsername = "mysql-procurement-other-" + suffix;
        Admin otherManager = new Admin();
        otherManager.setUsername(otherUsername);
        otherManager.setPassword("test-only-password");
        admins.saveAndFlush(otherManager);
        assertThrows(IllegalArgumentException.class,
                () -> procurement.receiveGoods(draft.id(), firstReceiptRequest, otherUsername),
                "A different staff member must not replay another user's goods receipt key");
        assertEquals("PARTIALLY_RECEIVED", procurement.getPurchaseOrder(draft.id()).status());
        assertEquals(4, balances.findByLocationIdAndVariantId(location.getId(), variant.getId())
                .orElseThrow().getOnHandQuantity(),
                "A retried receipt must not add the same stock twice");

        GoodsReceiptResponse finalReceipt = procurement.receiveGoods(
                draft.id(),
                new GoodsReceiptRequest("Final unit received", "MYSQL-GR-2-" + suffix,
                        List.of(new GoodsReceiptItemRequest(lineId, 1))),
                username
        );
        assertEquals("RECEIVED", procurement.getPurchaseOrder(draft.id()).status());
        assertEquals(5, balances.findByLocationIdAndVariantId(location.getId(), variant.getId())
                .orElseThrow().getOnHandQuantity());

        SupplierReturnRequest returnRequest = new SupplierReturnRequest(
                "Two units returned to supplier", "MYSQL-SR-" + suffix,
                List.of(new SupplierReturnItemRequest(lineId, 2))
        );
        SupplierReturnResponse supplierReturn = procurement.returnGoodsToSupplier(draft.id(), returnRequest, username);
        SupplierReturnResponse supplierReturnReplay = procurement.returnGoodsToSupplier(draft.id(), returnRequest, username);
        assertEquals(supplierReturn.id(), supplierReturnReplay.id());
        assertThrows(IllegalArgumentException.class,
                () -> procurement.returnGoodsToSupplier(draft.id(), returnRequest, otherUsername),
                "A different staff member must not replay another user's supplier return key");
        assertEquals(3, balances.findByLocationIdAndVariantId(location.getId(), variant.getId())
                .orElseThrow().getOnHandQuantity(),
                "A retried supplier return must not deduct stock twice");

        ProcurementCostReportResponse report = procurement.getProcurementCostReport(
                location.getId(), LocalDate.now(), LocalDate.now()
        );
        assertEquals(5L, report.receivedQuantity());
        assertEquals(2L, report.returnedQuantity());
        assertEquals(new BigDecimal("175.00"), report.receivedCost());
        assertEquals(new BigDecimal("70.00"), report.returnedCost());
        assertEquals(new BigDecimal("105.00"), report.netRecordedProcurementCost());
        assertEquals(3L, report.totalEntries());
        assertEquals(3, report.entries().size());
        assertEquals(List.of("RECEIVED", "RECEIVED", "SUPPLIER_RETURN"),
                report.entries().stream().map(ProcurementCostReportResponse.Entry::type).toList());

        var firstPage = procurement.getProcurementCostReportEntries(
                location.getId(), LocalDate.now(), LocalDate.now(), 0, 1
        );
        var secondPage = procurement.getProcurementCostReportEntries(
                location.getId(), LocalDate.now(), LocalDate.now(), 1, 1
        );
        assertEquals(3L, firstPage.getTotalElements());
        assertEquals(1, firstPage.getContent().size());
        assertTrue(firstPage.hasNext());
        assertEquals("RECEIVED", firstPage.getContent().get(0).type());
        assertEquals(1, secondPage.getContent().size());
        assertTrue(secondPage.hasNext());
        assertEquals("RECEIVED", secondPage.getContent().get(0).type());
        var thirdPage = procurement.getProcurementCostReportEntries(
                location.getId(), LocalDate.now(), LocalDate.now(), 2, 1
        );
        assertEquals(1, thirdPage.getContent().size());
        assertFalse(thirdPage.hasNext());
        assertEquals("SUPPLIER_RETURN", thirdPage.getContent().get(0).type());
    }

    @Test
    void failedMultiLineGoodsReceiptRollsBackEarlierInventoryAndPurchaseOrderChanges() {
        String suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        String username = "mysql-procurement-rollback-" + suffix;

        Admin manager = new Admin();
        manager.setUsername(username);
        manager.setPassword("test-only-password");
        admins.saveAndFlush(manager);

        InventoryLocation location = new InventoryLocation();
        location.setCode("PR-RB-" + suffix);
        location.setName("MySQL Procurement Rollback " + suffix);
        location.setActive(true);
        location = locations.saveAndFlush(location);

        Product firstProduct = new Product();
        firstProduct.setName("Rollback First " + suffix);
        firstProduct.setPrice(new BigDecimal("100.00"));
        firstProduct.setStockQuantity(0);
        firstProduct.setActive(true);
        firstProduct = products.saveAndFlush(firstProduct);

        ProductVariant firstVariant = new ProductVariant();
        firstVariant.setProduct(firstProduct);
        firstVariant.setSku("PR-RB-A-" + suffix);
        firstVariant.setVariantName("Black");
        firstVariant.setAttributes(Map.of("color", "Black"));
        firstVariant.setActive(true);
        firstVariant = variants.saveAndFlush(firstVariant);

        Product secondProduct = new Product();
        secondProduct.setName("Rollback Second " + suffix);
        secondProduct.setPrice(new BigDecimal("100.00"));
        secondProduct.setStockQuantity(0);
        secondProduct.setActive(true);
        secondProduct = products.saveAndFlush(secondProduct);

        ProductVariant secondVariant = new ProductVariant();
        secondVariant.setProduct(secondProduct);
        secondVariant.setSku("PR-RB-B-" + suffix);
        secondVariant.setVariantName("Brown");
        secondVariant.setAttributes(Map.of("color", "Brown"));
        secondVariant.setActive(true);
        secondVariant = variants.saveAndFlush(secondVariant);

        SupplierResponse supplier = procurement.createSupplier(
                new SupplierCreateRequest("Rollback Supplier " + suffix, "Contact", "9876543210", null, "Test address")
        );
        PurchaseOrderResponse draft = procurement.createPurchaseOrder(
                new PurchaseOrderCreateRequest(
                        supplier.id(), location.getId(), "Verify receipt transaction rollback",
                        List.of(
                                new PurchaseOrderItemRequest(firstVariant.getId(), 2, new BigDecimal("35.00")),
                                new PurchaseOrderItemRequest(secondVariant.getId(), 2, new BigDecimal("40.00"))
                        ),
                        "MYSQL-PO-RB-" + suffix
                ),
                username
        );
        procurement.submitPurchaseOrder(draft.id());

        secondProduct.setActive(false);
        products.saveAndFlush(secondProduct);

        assertThrows(nmk_backend.exception.InvalidInventoryOperationException.class, () -> procurement.receiveGoods(
                draft.id(),
                new GoodsReceiptRequest(
                        "Second line is intentionally no longer receivable",
                        "MYSQL-GR-RB-" + suffix,
                        List.of(
                                new GoodsReceiptItemRequest(draft.items().get(0).id(), 1),
                                new GoodsReceiptItemRequest(draft.items().get(1).id(), 1)
                        )
                ),
                username
        ));

        assertEquals("ORDERED", procurement.getPurchaseOrder(draft.id()).status());
        assertTrue(procurement.getGoodsReceipts(draft.id(), 0, 25).isEmpty(),
                "The failed receipt document must roll back");
        assertTrue(balances.findByLocationIdAndVariantId(location.getId(), firstVariant.getId()).isEmpty(),
                "The first line's stock increase must roll back when a later line fails");
        assertTrue(balances.findByLocationIdAndVariantId(location.getId(), secondVariant.getId()).isEmpty());
    }
    @Test
    void directReceiptUsesPerDeliveryPurchaseCostAndPostsInvoiceAdjustmentsWithoutChangingSellingPrice() {
        String suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        String username = "mysql-direct-grn-" + suffix;

        Admin manager = new Admin();
        manager.setUsername(username);
        manager.setPassword("test-only-password");
        admins.saveAndFlush(manager);

        InventoryLocation location = new InventoryLocation();
        location.setCode("DGRN-" + suffix);
        location.setName("Direct GRN " + suffix);
        location.setActive(true);
        location = locations.saveAndFlush(location);

        Product product = new Product();
        product.setName("Direct GRN Product " + suffix);
        product.setPrice(new BigDecimal("499.00"));
        product.setStockQuantity(0);
        product.setActive(true);
        product = products.saveAndFlush(product);

        ProductVariant variant = new ProductVariant();
        variant.setProduct(product);
        variant.setSku("DGRN-" + suffix);
        variant.setVariantName("Small / Blue");
        variant.setAttributes(Map.of("size", "Small", "color", "Blue"));
        variant.setSellingPriceOverride(new BigDecimal("599.00"));
        variant.setActive(true);
        variant = variants.saveAndFlush(variant);

        SupplierResponse supplier = procurement.createSupplier(
                new SupplierCreateRequest("Direct GRN Supplier " + suffix, "Contact", "9876543210", null, "Test address")
        );

        // The MySQL test profile creates JPA-mapped tables; these direct-GRN ledger
        // tables are intentionally managed by manual SQL migrations in deployment.
        jdbcTemplate.execute("""
                CREATE TABLE IF NOT EXISTS direct_goods_receipts (
                    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
                    receipt_number VARCHAR(50) NOT NULL,
                    supplier_id BIGINT NOT NULL,
                    location_id BIGINT NOT NULL,
                    status VARCHAR(20) NOT NULL,
                    reason VARCHAR(500) NOT NULL,
                    idempotency_key VARCHAR(100) NOT NULL,
                    request_fingerprint VARCHAR(64) NOT NULL,
                    created_by_username VARCHAR(100) NOT NULL,
                    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
                    confirmed_by_username VARCHAR(100) NULL,
                    confirmed_at DATETIME(6) NULL,
                    cgst DECIMAL(14,2) NOT NULL DEFAULT 0.00,
                    sgst DECIMAL(14,2) NOT NULL DEFAULT 0.00,
                    igst DECIMAL(14,2) NOT NULL DEFAULT 0.00,
                    discount DECIMAL(14,2) NOT NULL DEFAULT 0.00,
                    charges DECIMAL(14,2) NOT NULL DEFAULT 0.00,
                    UNIQUE KEY uk_test_direct_grn_key (idempotency_key)
                ) ENGINE=InnoDB
                """);
        jdbcTemplate.execute("""
                CREATE TABLE IF NOT EXISTS direct_goods_receipt_items (
                    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
                    receipt_id BIGINT NOT NULL,
                    variant_id BIGINT NOT NULL,
                    expected_quantity INT NOT NULL,
                    received_quantity INT NOT NULL,
                    accepted_quantity INT NOT NULL,
                    damaged_quantity INT NOT NULL,
                    missing_quantity INT NOT NULL,
                    unit_cost DECIMAL(14,2) NOT NULL,
                    batch_number VARCHAR(100) NULL,
                    serial_number VARCHAR(150) NULL
                ) ENGINE=InnoDB
                """);
        jdbcTemplate.execute("""
                CREATE TABLE IF NOT EXISTS direct_supplier_returns (
                    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
                    return_number VARCHAR(40) NOT NULL,
                    direct_goods_receipt_id BIGINT NOT NULL,
                    supplier_id BIGINT NOT NULL,
                    location_id BIGINT NOT NULL,
                    reason VARCHAR(500) NOT NULL,
                    idempotency_key VARCHAR(100) NOT NULL,
                    request_fingerprint CHAR(64) NULL,
                    created_by_username VARCHAR(100) NOT NULL,
                    status VARCHAR(20) NOT NULL DEFAULT 'CONFIRMED',
                    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
                    UNIQUE KEY uk_test_direct_supplier_return_key (idempotency_key)
                ) ENGINE=InnoDB
                """);
        jdbcTemplate.execute("""
                CREATE TABLE IF NOT EXISTS direct_supplier_return_items (
                    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
                    return_id BIGINT NOT NULL,
                    variant_id BIGINT NOT NULL,
                    quantity INT NOT NULL,
                    unit_cost DECIMAL(12,2) NOT NULL DEFAULT 0.00
                ) ENGINE=InnoDB
                """);
        jdbcTemplate.execute("""
                CREATE TABLE IF NOT EXISTS supplier_bill_items (
                    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
                    supplier_bill_id BIGINT NOT NULL,
                    direct_goods_receipt_item_id BIGINT NOT NULL,
                    variant_id BIGINT NOT NULL,
                    accepted_quantity INT NOT NULL,
                    unit_cost DECIMAL(14,2) NOT NULL,
                    line_amount DECIMAL(14,2) NOT NULL,
                    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
                    UNIQUE KEY uk_test_supplier_bill_receipt_line (direct_goods_receipt_item_id)
                ) ENGINE=InnoDB
                """);

        Map<String, Object> request = Map.of(
                "supplierId", supplier.id(),
                "locationId", location.getId(),
                "reason", "Supplier delivery with invoice adjustments",
                "idempotencyKey", "DGRN-TEST-" + suffix,
                "cgst", new BigDecimal("31.50"),
                "sgst", new BigDecimal("31.50"),
                "igst", BigDecimal.ZERO,
                "discount", new BigDecimal("20.00"),
                "charges", new BigDecimal("10.00"),
                "items", List.of(Map.of(
                        "variantId", variant.getId(),
                        "expectedQuantity", 10,
                        "receivedQuantity", 8,
                        "acceptedQuantity", 7,
                        "damagedQuantity", 1,
                        "unitCost", new BigDecimal("100.00")
                ))
        );

        Map<String, Object> draft = directGoodsReceipts.create(request, username);
        assertEquals("DRAFT", draft.get("status"));
        long receiptId = ((Number) draft.get("id")).longValue();

        Map<String, Object> confirmed = directGoodsReceipts.confirm(receiptId, username);
        assertEquals("CONFIRMED", confirmed.get("status"));
        assertEquals(new BigDecimal("700.00"), confirmed.get("goodsSubtotal"));
        assertEquals(new BigDecimal("753.00"), confirmed.get("netPayable"));

        @SuppressWarnings("unchecked")
        Map<String, Object> bill = (Map<String, Object>) confirmed.get("supplierBill");
        assertNotNull(bill);
        assertEquals(new BigDecimal("753.00"), bill.get("supplierBillAmount"));
        assertEquals(new BigDecimal("753.00"), bill.get("outstandingAmount"));

        long billId = ((Number) bill.get("supplierBillId")).longValue();
        assertEquals(new BigDecimal("700.00"), jdbcTemplate.queryForObject(
                "SELECT line_amount FROM supplier_bill_items WHERE supplier_bill_id = ? " +
                         "AND direct_goods_receipt_item_id IN " +
                         "(SELECT id FROM direct_goods_receipt_items WHERE receipt_id = ?)",
                BigDecimal.class, billId, receiptId
        ));
        assertEquals(new BigDecimal("31.50"), jdbcTemplate.queryForObject(
                "SELECT cgst FROM supplier_bills WHERE id = ?", BigDecimal.class, billId
        ));
        assertEquals(new BigDecimal("20.00"), jdbcTemplate.queryForObject(
                "SELECT discount FROM supplier_bills WHERE id = ?", BigDecimal.class, billId
        ));
        assertEquals(7, balances.findByLocationIdAndVariantId(location.getId(), variant.getId())
                .orElseThrow().getOnHandQuantity());

        Product unchangedProduct = products.findById(product.getId()).orElseThrow();
        ProductVariant unchangedVariant = variants.findById(variant.getId()).orElseThrow();
        assertEquals(new BigDecimal("499.00"), unchangedProduct.getPrice());
        assertEquals(new BigDecimal("599.00"), unchangedVariant.getSellingPriceOverride());

        @SuppressWarnings("unchecked")
        Map<String, Object> confirmedLine = (Map<String, Object>) ((List<?>) confirmed.get("items")).get(0);
        assertEquals(new BigDecimal("599.00"), confirmedLine.get("sellingPrice"));
        assertEquals(new BigDecimal("100.00"), confirmedLine.get("unitCost"));

         // Idempotency keys belong to the staff member who created the operation.
         assertEquals(receiptId, ((Number) directGoodsReceipts.create(request, username).get("id")).longValue());
         String otherUsername = "mysql-direct-grn-other-" + suffix;
         Admin otherAdmin = new Admin();
         otherAdmin.setUsername(otherUsername);
         otherAdmin.setPassword("test-only-password");
         otherAdmin.setRole("ADMIN");
         otherAdmin.setEnabled(true);
         admins.saveAndFlush(otherAdmin);
         assertThrows(IllegalArgumentException.class,
                 () -> directGoodsReceipts.create(request, otherUsername),
                 "Another administrator must not replay the original direct-GRN idempotency key");

         Map<String, Object> returnRequest = Map.of(
                 "directGoodsReceiptId", receiptId,
                 "reason", "Return two accepted units to supplier",
                 "idempotencyKey", "DRET-TEST-" + suffix,
                 "items", List.of(Map.of("variantId", variant.getId(), "quantity", 2))
         );
         Map<String, Object> firstReturn = directSupplierReturns.create(returnRequest, username);
         long returnId = ((Number) firstReturn.get("id")).longValue();
         Map<String, Object> replayedReturn = directSupplierReturns.create(returnRequest, username);
         assertEquals(returnId, ((Number) replayedReturn.get("id")).longValue());
         assertEquals(5, balances.findByLocationIdAndVariantId(location.getId(), variant.getId())
                 .orElseThrow().getOnHandQuantity(),
                 "A retried supplier return must not deduct stock twice");
         assertThrows(IllegalArgumentException.class,
                 () -> directSupplierReturns.create(returnRequest, otherUsername),
                 "Another administrator must not replay the original supplier-return idempotency key");

         Map<String, Object> excessiveReturn = Map.of(
                 "directGoodsReceiptId", receiptId,
                 "reason", "Attempt to return more than the remaining accepted quantity",
                 "idempotencyKey", "DRET-EXCESS-" + suffix,
                 "items", List.of(Map.of("variantId", variant.getId(), "quantity", 6))
         );
         assertThrows(IllegalArgumentException.class,
                 () -> directSupplierReturns.create(excessiveReturn, username));
         assertEquals(5, balances.findByLocationIdAndVariantId(location.getId(), variant.getId())
                 .orElseThrow().getOnHandQuantity(),
                 "An over-return must not change stock");
    }

}
