package nmk_backend.controller;

import jakarta.validation.Valid;
import nmk_backend.dto.*;
import nmk_backend.service.ProcurementService;
import nmk_backend.service.SupplierAccountService;
import nmk_backend.service.AdminActionAuthorizationService;
import nmk_backend.service.AdminLocationAccessService;
import nmk_backend.repository.PurchaseOrderRepository;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.Map;
import java.time.LocalDate;

@RestController
@RequestMapping("/api/admin/procurement")
public class ProcurementController {

    private final ProcurementService procurementService;
    private final SupplierAccountService supplierAccountService;
    private final AdminActionAuthorizationService authorizationService;
    private final AdminLocationAccessService locationAccessService;
    private final PurchaseOrderRepository purchaseOrderRepository;

    public ProcurementController(
            ProcurementService procurementService,
            SupplierAccountService supplierAccountService,
            AdminActionAuthorizationService authorizationService,
            AdminLocationAccessService locationAccessService,
            PurchaseOrderRepository purchaseOrderRepository
    ) {
        this.procurementService = procurementService;
        this.supplierAccountService = supplierAccountService;
        this.authorizationService = authorizationService;
        this.locationAccessService = locationAccessService;
        this.purchaseOrderRepository = purchaseOrderRepository;
    }

    @GetMapping("/suppliers")
    public ResponseEntity<?> getSuppliers(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "50") int size,
            Authentication authentication
    ) {
        try {
            var suppliers = procurementService.getSuppliers(page, size);
            boolean administrator = authentication != null && authentication.getAuthorities().stream()
                    .anyMatch(authority -> "ROLE_ADMIN".equals(authority.getAuthority()));
            // Managers need supplier names/contact details for receiving, but not bank account data.
            return ResponseEntity.ok(administrator
                    ? suppliers
                    : suppliers.map(SupplierDirectoryResponse::from));
        } catch (IllegalArgumentException exception) {
            return badRequest(exception);
        }
    }

    @PostMapping("/suppliers")
    public ResponseEntity<?> createSupplier(@Valid @RequestBody SupplierCreateRequest request,
            Authentication authentication) {
        ResponseEntity<?> denied = administratorOnly(authentication);
        if (denied != null) return denied;
        try {
            return ResponseEntity.status(HttpStatus.CREATED).body(procurementService.createSupplier(request));
        } catch (DataIntegrityViolationException exception) {
            // Supplier-name duplicates are translated by the service. Any integrity
            // violation reaching this layer may be a different database constraint.
            return conflict("Supplier could not be saved because a related database constraint was violated");
        } catch (IllegalArgumentException exception) {
            return badRequest(exception);
        }
    }

    @PutMapping("/suppliers/{supplierId}")
    public ResponseEntity<?> updateSupplier(@PathVariable Long supplierId,
            @Valid @RequestBody SupplierCreateRequest request, Authentication authentication) {
        ResponseEntity<?> denied = administratorOnly(authentication);
        if (denied != null) return denied;
        try {
            return ResponseEntity.ok(procurementService.updateSupplier(supplierId, request));
        } catch (DataIntegrityViolationException exception) {
            return conflict("Supplier could not be updated because a related database constraint was violated");
        } catch (IllegalArgumentException exception) {
            return badRequest(exception);
        }
    }

    @PatchMapping("/suppliers/{supplierId}/active")
    public ResponseEntity<?> setSupplierActive(
            @PathVariable Long supplierId,
            @Valid @RequestBody SupplierStatusRequest request,
            Authentication authentication
    ) {
        ResponseEntity<?> denied = administratorOnly(authentication);
        if (denied != null) return denied;
        try {
            return ResponseEntity.ok(procurementService.setSupplierActive(supplierId, request.active()));
        } catch (IllegalArgumentException exception) {
            return badRequest(exception);
        }
    }

    @GetMapping("/cost-report")
    public ResponseEntity<?> getProcurementCostReport(
            @RequestParam Long locationId,
            @RequestParam java.time.LocalDate from,
            @RequestParam java.time.LocalDate to,
            Authentication authentication
    ) {
        ResponseEntity<?> denied = locationAccessFailure(authentication, locationId);
        if (denied != null) return denied;
        try {
            return ResponseEntity.ok(procurementService.getProcurementCostReport(locationId, from, to));
        } catch (IllegalArgumentException exception) {
            return badRequest(exception);
        }
    }

    @GetMapping("/cost-report/entries")
    public ResponseEntity<?> getProcurementCostReportEntries(
            @RequestParam Long locationId,
            @RequestParam java.time.LocalDate from,
            @RequestParam java.time.LocalDate to,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "50") int size,
            Authentication authentication
    ) {
        ResponseEntity<?> denied = locationAccessFailure(authentication, locationId);
        if (denied != null) return denied;
        try {
            return ResponseEntity.ok(procurementService.getProcurementCostReportEntries(
                    locationId, from, to, page, size
            ));
        } catch (IllegalArgumentException exception) {
            return badRequest(exception);
        }
    }

    @GetMapping("/purchase-orders")
    public ResponseEntity<?> getPurchaseOrders(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "25") int size,
            Authentication authentication
    ) {
        try {
            if ("ADMIN".equals(role(authentication))) {
                return ResponseEntity.ok(procurementService.getPurchaseOrders(page, size));
            }
            return ResponseEntity.ok(procurementService.getPurchaseOrders(
                    page, size, locationAccessService.getAccessibleLocationIds(
                            authentication.getName(), role(authentication)
                    )
            ));
        } catch (IllegalArgumentException exception) {
            return badRequest(exception);
        }
    }

    @GetMapping("/purchase-orders/{purchaseOrderId}")
    public ResponseEntity<?> getPurchaseOrder(
            @PathVariable Long purchaseOrderId,
            Authentication authentication
    ) {
        ResponseEntity<?> denied = purchaseOrderAccessFailure(purchaseOrderId, authentication);
        if (denied != null) return denied;
        try {
            return ResponseEntity.ok(procurementService.getPurchaseOrder(purchaseOrderId));
        } catch (IllegalArgumentException exception) {
            return badRequest(exception);
        }
    }

    @GetMapping("/purchase-orders/{purchaseOrderId}/receipts")
    public ResponseEntity<?> getGoodsReceipts(
            @PathVariable Long purchaseOrderId,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "25") int size,
            Authentication authentication
    ) {
        ResponseEntity<?> denied = purchaseOrderAccessFailure(purchaseOrderId, authentication);
        if (denied != null) return denied;
        try {
            return ResponseEntity.ok(procurementService.getGoodsReceipts(purchaseOrderId, page, size));
        } catch (IllegalArgumentException exception) {
            return badRequest(exception);
        }
    }

    @GetMapping("/purchase-orders/{purchaseOrderId}/supplier-returns")
    public ResponseEntity<?> getSupplierReturns(
            @PathVariable Long purchaseOrderId,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "25") int size,
            Authentication authentication
    ) {
        ResponseEntity<?> denied = purchaseOrderAccessFailure(purchaseOrderId, authentication);
        if (denied != null) return denied;
        try {
            return ResponseEntity.ok(procurementService.getSupplierReturns(purchaseOrderId, page, size));
        } catch (IllegalArgumentException exception) {
            return badRequest(exception);
        }
    }

    @PostMapping("/purchase-orders")
    public ResponseEntity<?> createPurchaseOrder(
            @Valid @RequestBody PurchaseOrderCreateRequest request,
            Authentication authentication
    ) {
        ResponseEntity<?> denied = locationAccessFailure(authentication, request.locationId());
        if (denied != null) return denied;
        try {
            return ResponseEntity.status(HttpStatus.CREATED).body(
                    procurementService.createPurchaseOrder(request, authentication.getName())
            );
        } catch (DataIntegrityViolationException exception) {
            return conflict("A purchase order could not be saved because a related record changed");
        } catch (IllegalArgumentException exception) {
            return badRequest(exception);
        }
    }

    @PostMapping("/purchase-orders/{purchaseOrderId}/submit")
    public ResponseEntity<?> submitPurchaseOrder(
            @PathVariable Long purchaseOrderId,
            @RequestHeader(value = "X-Admin-Action-Authorization", required = false) String authorizationToken,
            Authentication authentication
    ) {
        ResponseEntity<?> denied = purchaseOrderAccessFailure(purchaseOrderId, authentication);
        if (denied != null) return denied;
        try {
            authorizationService.consumeAuthorization(authentication.getName(), authorizationToken, "PURCHASE_ORDER_SUBMIT");
        } catch (IllegalArgumentException exception) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(Map.of("message", exception.getMessage()));
        }
        try {
            return ResponseEntity.ok(procurementService.submitPurchaseOrder(purchaseOrderId));
        } catch (IllegalArgumentException exception) {
            return badRequest(exception);
        }
    }

    @PostMapping("/purchase-orders/{purchaseOrderId}/receive")
    public ResponseEntity<?> receiveGoods(
            @PathVariable Long purchaseOrderId,
            @Valid @RequestBody GoodsReceiptRequest request,
            @RequestHeader(value = "X-Admin-Action-Authorization", required = false) String authorizationToken,
            Authentication authentication
    ) {
        ResponseEntity<?> denied = purchaseOrderAccessFailure(purchaseOrderId, authentication);
        if (denied != null) return denied;
        try {
            authorizationService.consumeAuthorization(authentication.getName(), authorizationToken, "GOODS_RECEIPT");
        } catch (IllegalArgumentException exception) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(Map.of("message", exception.getMessage()));
        }
        try {
            return ResponseEntity.status(HttpStatus.CREATED).body(
                    procurementService.receiveGoods(purchaseOrderId, request, authentication.getName())
            );
        } catch (DataIntegrityViolationException exception) {
            return conflict("Goods receipt idempotency key was already used or a related record changed");
        } catch (IllegalArgumentException exception) {
            return badRequest(exception);
        }
    }

    @PostMapping("/purchase-orders/{purchaseOrderId}/supplier-returns")
    public ResponseEntity<?> returnGoods(
            @PathVariable Long purchaseOrderId,
            @Valid @RequestBody SupplierReturnRequest request,
            @RequestHeader(value = "X-Admin-Action-Authorization", required = false) String authorizationToken,
            Authentication authentication
    ) {
        ResponseEntity<?> denied = purchaseOrderAccessFailure(purchaseOrderId, authentication);
        if (denied != null) return denied;
        try {
            authorizationService.consumeAuthorization(authentication.getName(), authorizationToken, "SUPPLIER_RETURN");
        } catch (IllegalArgumentException exception) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(Map.of("message", exception.getMessage()));
        }
        try {
            return ResponseEntity.status(HttpStatus.CREATED).body(
                    procurementService.returnGoodsToSupplier(purchaseOrderId, request, authentication.getName())
            );
        } catch (DataIntegrityViolationException exception) {
            return conflict("Supplier return idempotency key was already used or a related record changed");
        } catch (IllegalArgumentException exception) {
            return badRequest(exception);
        }
    }

    @GetMapping("/suppliers/{supplierId}/payables-aging")
    public ResponseEntity<?> getSupplierPayablesAging(
            @PathVariable Long supplierId,
            @RequestParam(required = false) LocalDate asOfDate,
            Authentication authentication
    ) {
        ResponseEntity<?> denied = administratorOnly(authentication);
        if (denied != null) return denied;
        try {
            return ResponseEntity.ok(supplierAccountService.getPayablesAging(
                    supplierId, asOfDate, authentication.getName()
            ));
        } catch (IllegalArgumentException exception) {
            return badRequest(exception);
        }
    }

    @GetMapping("/suppliers/{supplierId}/bills")
    public ResponseEntity<?> getSupplierBills(
            @PathVariable Long supplierId,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "25") int size,
            Authentication authentication
    ) {
        ResponseEntity<?> denied = administratorOnly(authentication);
        if (denied != null) return denied;
        try {
            return ResponseEntity.ok(supplierAccountService.getBills(supplierId, page, size, authentication.getName()));
        } catch (IllegalArgumentException exception) {
            return badRequest(exception);
        }
    }

    @GetMapping("/supplier-bills")
    public ResponseEntity<?> getAllSupplierBills(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "25") int size,
            Authentication authentication
    ) {
        ResponseEntity<?> denied = administratorOnly(authentication);
        if (denied != null) return denied;
        try {
            return ResponseEntity.ok(supplierAccountService.getAllBills(page, size, authentication.getName()));
        } catch (IllegalArgumentException exception) {
            return badRequest(exception);
        }
    }

    @GetMapping("/supplier-bills/{billId}/items")
    public ResponseEntity<?> getSupplierBillItems(@PathVariable Long billId, Authentication authentication) {
        ResponseEntity<?> denied = administratorOnly(authentication);
        if (denied != null) return denied;
        try {
            return ResponseEntity.ok(supplierAccountService.getBillItems(billId, authentication.getName()));
        } catch (IllegalArgumentException exception) {
            return badRequest(exception);
        }
    }

    @PostMapping("/supplier-bills")
    public ResponseEntity<?> createSupplierBill(
            @Valid @RequestBody SupplierBillCreateRequest request,
            @RequestHeader(value = "X-Admin-Action-Authorization", required = false) String authorizationToken,
            Authentication authentication
    ) {
        ResponseEntity<?> denied = administratorOnly(authentication);
        if (denied != null) return denied;
        try {
            authorizationService.consumeAuthorization(authentication.getName(), authorizationToken, "SUPPLIER_BILL_POST");
        } catch (IllegalArgumentException exception) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(Map.of("message", exception.getMessage()));
        }
        try {
            return ResponseEntity.status(HttpStatus.CREATED)
                    .body(supplierAccountService.createBill(request, authentication.getName()));
        } catch (DataIntegrityViolationException exception) {
            return conflict("Supplier bill invoice number or idempotency key already exists");
        } catch (IllegalArgumentException exception) {
            return badRequest(exception);
        }
    }

    @PostMapping("/supplier-bills/{billId}/payments")
    public ResponseEntity<?> recordSupplierPayment(
            @PathVariable Long billId,
            @Valid @RequestBody SupplierPaymentRequest request,
            @RequestHeader(value = "X-Admin-Action-Authorization", required = false) String authorizationToken,
            Authentication authentication
    ) {
        ResponseEntity<?> denied = administratorOnly(authentication);
        if (denied != null) return denied;
        try {
            authorizationService.consumeAuthorization(authentication.getName(), authorizationToken, "SUPPLIER_PAYMENT");
        } catch (IllegalArgumentException exception) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(Map.of("message", exception.getMessage()));
        }
        try {
            return ResponseEntity.status(HttpStatus.CREATED).body(supplierAccountService.recordPayment(
                    billId, request, authentication.getName(), role(authentication)
            ));
        } catch (DataIntegrityViolationException exception) {
            return conflict("Supplier payment idempotency key already exists or the bill balance changed");
        } catch (IllegalArgumentException exception) {
            return badRequest(exception);
        }
    }

    @PostMapping("/supplier-bills/{billId}/credit-notes")
    public ResponseEntity<?> recordSupplierCreditNote(
            @PathVariable Long billId,
            @Valid @RequestBody SupplierCreditNoteRequest request,
            @RequestHeader(value = "X-Admin-Action-Authorization", required = false) String authorizationToken,
            Authentication authentication
    ) {
        ResponseEntity<?> denied = administratorOnly(authentication);
        if (denied != null) return denied;
        try {
            authorizationService.consumeAuthorization(authentication.getName(), authorizationToken, "SUPPLIER_CREDIT_NOTE");
        } catch (IllegalArgumentException exception) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(Map.of("message", exception.getMessage()));
        }
        try {
            return ResponseEntity.status(HttpStatus.CREATED)
                    .body(supplierAccountService.recordCreditNote(billId, request, authentication.getName()));
        } catch (DataIntegrityViolationException exception) {
            return conflict("Supplier credit note number or idempotency key already exists");
        } catch (IllegalArgumentException exception) {
            return badRequest(exception);
        }
    }

    @GetMapping("/supplier-bills/{billId}/credit-notes")
    public ResponseEntity<?> getSupplierCreditNotes(@PathVariable Long billId, Authentication authentication) {
        ResponseEntity<?> denied = administratorOnly(authentication);
        if (denied != null) return denied;
        try {
            return ResponseEntity.ok(supplierAccountService.getCreditNotes(billId, authentication.getName()));
        } catch (IllegalArgumentException exception) {
            return badRequest(exception);
        }
    }

    @GetMapping("/supplier-bills/{billId}/payments")
    public ResponseEntity<?> getSupplierPayments(@PathVariable Long billId, Authentication authentication) {
        ResponseEntity<?> denied = administratorOnly(authentication);
        if (denied != null) return denied;
        try {
            return ResponseEntity.ok(supplierAccountService.getPayments(billId, authentication.getName()));
        } catch (IllegalArgumentException exception) {
            return badRequest(exception);
        }
    }

    @GetMapping("/supplier-bills/{billId}/landed-cost-allocations")
    public ResponseEntity<?> getLandedCostAllocations(@PathVariable Long billId, Authentication authentication) {
        ResponseEntity<?> denied = administratorOnly(authentication);
        if (denied != null) return denied;
        try {
            return ResponseEntity.ok(supplierAccountService.getLandedCostAllocations(billId, authentication.getName()));
        } catch (IllegalArgumentException exception) {
            return badRequest(exception);
        }
    }

    private ResponseEntity<?> administratorOnly(Authentication authentication) {
        if (authentication == null || authentication.getAuthorities().stream()
                .noneMatch(authority -> "ROLE_ADMIN".equals(authority.getAuthority()))) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN)
                    .body(Map.of("message", "Only administrators may access this supplier operation"));
        }
        return null;
    }

    private ResponseEntity<?> purchaseOrderAccessFailure(Long purchaseOrderId, Authentication authentication) {
        if (authentication == null || authentication.getName() == null || authentication.getName().isBlank()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(Map.of("message", "Staff authentication is required"));
        }
        var order = purchaseOrderRepository.findById(purchaseOrderId).orElse(null);
        if (order == null) return null;
        return locationAccessFailure(authentication, order.getLocation().getId());
    }

    private ResponseEntity<?> locationAccessFailure(Authentication authentication, Long locationId) {
        if (authentication == null || authentication.getName() == null || authentication.getName().isBlank()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(Map.of("message", "Staff authentication is required"));
        }
        try {
            locationAccessService.assertCanAccess(authentication.getName(), role(authentication), locationId);
            return null;
        } catch (IllegalArgumentException exception) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(Map.of(
                    "message", exception.getMessage() == null
                            ? "You are not assigned to this inventory location"
                            : exception.getMessage()
            ));
        }
    }

    private String role(Authentication authentication) {
        return authentication.getAuthorities().stream().map(org.springframework.security.core.GrantedAuthority::getAuthority)
                .filter(value -> value.startsWith("ROLE_")).map(value -> value.substring(5))
                .findFirst().orElse("CASHIER");
    }

    private ResponseEntity<?> badRequest(IllegalArgumentException exception) {
        return ResponseEntity.badRequest().body(Map.of(
                "message", exception.getMessage() == null ? "Invalid procurement request" : exception.getMessage()
        ));
    }

    private ResponseEntity<?> conflict(String message) {
        return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("message", message));
    }
}