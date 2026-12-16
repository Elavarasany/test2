package nmk_backend.controller;

import jakarta.validation.Valid;
import nmk_backend.dto.InventoryBalanceResponse;
import nmk_backend.dto.InventoryAdjustmentRequest;
import nmk_backend.dto.InventoryReceiptRequest;
import nmk_backend.dto.InventoryOpeningCostRequest;
import nmk_backend.dto.InventoryReorderLevelRequest;
import nmk_backend.dto.ProductRemovalRequest;
import nmk_backend.exception.InventoryConflictException;
import nmk_backend.exception.InvalidInventoryOperationException;
import nmk_backend.exception.InventoryNotFoundException;
import nmk_backend.entity.Admin;
import nmk_backend.repository.AdminRepository;
import nmk_backend.service.AdminActionAuthorizationService;
import nmk_backend.service.AdminLocationAccessService;
import nmk_backend.service.InventoryService;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping("/api/admin/inventory")
public class InventoryController {

    private final InventoryService inventoryService;
    private final AdminRepository adminRepository;
    private final AdminActionAuthorizationService authorizationService;
    private final AdminLocationAccessService locationAccessService;

    public InventoryController(
            InventoryService inventoryService,
            AdminRepository adminRepository,
            AdminActionAuthorizationService authorizationService,
            AdminLocationAccessService locationAccessService
    ) {
        this.inventoryService = inventoryService;
        this.adminRepository = adminRepository;
        this.authorizationService = authorizationService;
        this.locationAccessService = locationAccessService;
    }

    @GetMapping("/balances")
    public ResponseEntity<?> getInventoryBalances(
            @RequestParam Long locationId,
            Authentication authentication
    ) {
        ResponseEntity<?> denied = locationAccessFailure(authentication, locationId);
        if (denied != null) return denied;
        try {
            return ResponseEntity.ok(
                    inventoryService.getInventoryBalances(locationId).stream()
                            .map(InventoryBalanceResponse::from)
                            .toList()
            );
        } catch (IllegalArgumentException exception) {
            return ResponseEntity.badRequest().body(Map.of(
                    "message", exception.getMessage() == null
                            ? "Invalid inventory location"
                            : exception.getMessage()
            ));
        }
    }

    @GetMapping("/low-stock")
    public ResponseEntity<?> getLowStock(
            @RequestParam Long locationId,
            Authentication authentication
    ) {
        ResponseEntity<?> denied = locationAccessFailure(authentication, locationId);
        if (denied != null) return denied;
        try {
            return ResponseEntity.ok(inventoryService.getLowStockBalances(locationId));
        } catch (IllegalArgumentException exception) {
            return ResponseEntity.badRequest().body(Map.of("message", exception.getMessage()));
        }
    }

    @GetMapping("/movements")
    public ResponseEntity<?> getMovementHistory(
            @RequestParam Long locationId,
            @RequestParam(required = false) Long variantId,
            @RequestParam(required = false) String search,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "50") int size,
            Authentication authentication
    ) {
        ResponseEntity<?> denied = locationAccessFailure(authentication, locationId);
        if (denied != null) return denied;
        try {
            return ResponseEntity.ok(
                    inventoryService.getMovementHistory(locationId, variantId, search, page, size)
            );
        } catch (IllegalArgumentException exception) {
            return ResponseEntity.badRequest().body(Map.of(
                    "message", exception.getMessage() == null
                            ? "Invalid inventory movement history request"
                            : exception.getMessage()
            ));
        }
    }

    @PatchMapping("/reorder-level")
    public ResponseEntity<?> updateReorderLevel(
            @Valid @RequestBody InventoryReorderLevelRequest request,
            Authentication authentication
    ) {
        if (authentication == null || authentication.getName() == null
                || authentication.getName().isBlank()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(Map.of("message", "Admin authentication is required"));
        }
        ResponseEntity<?> denied = locationAccessFailure(authentication, request.locationId());
        if (denied != null) return denied;
        try {
            var balance = inventoryService.updateReorderLevel(
                    request.locationId(), request.variantId(),
                    request.reorderLevel(), authentication.getName()
            );
            return ResponseEntity.ok(InventoryBalanceResponse.from(balance));
        } catch (IllegalArgumentException exception) {
            return ResponseEntity.badRequest().body(Map.of(
                    "message", exception.getMessage() == null ? "Invalid reorder level" : exception.getMessage()
            ));
        }
    }

    @PostMapping("/adjust")
    public ResponseEntity<?> adjustStock(
            @Valid @RequestBody InventoryAdjustmentRequest request,
            @RequestHeader(value = "X-Admin-Action-Authorization", required = false) String authorizationToken,
            Authentication authentication
    ) {
        if (authentication == null || authentication.getName() == null
                || authentication.getName().isBlank()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(
                    Map.of("message", "Admin authentication is required")
            );
        }

        ResponseEntity<?> denied = locationAccessFailure(authentication, request.getLocationId());
        if (denied != null) return denied;

        try {
            authorizationService.consumeAuthorization(authentication.getName(), authorizationToken, "INVENTORY_ADJUSTMENT");
        } catch (IllegalArgumentException exception) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(Map.of("message", exception.getMessage()));
        }

        Admin admin = adminRepository.findByUsername(authentication.getName())
                .orElse(null);
        if (admin == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(
                    Map.of("message", "Authenticated admin account was not found")
            );
        }

        try {
            var balance = inventoryService.adjustStockByAdmin(
                    request.getLocationId(),
                    request.getVariantId(),
                    request.getQuantityDelta(),
                    request.getIdempotencyKey(),
                    admin.getId(),
                    request.getReason(),
                    request.getUnitCost()
            );
            return ResponseEntity.ok(InventoryBalanceResponse.from(balance));
        } catch (DataIntegrityViolationException exception) {
            return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of(
                    "message",
                    "A stock adjustment with this idempotency key conflicts with an existing operation. Verify the request before retrying."
            ));
        } catch (IllegalArgumentException exception) {
            return ResponseEntity.badRequest().body(Map.of(
                    "message",
                    exception.getMessage() == null ? "Invalid stock adjustment" : exception.getMessage()
            ));
        }
    }


    @PostMapping({"/products/{productId}/remove", "/products/{productId}/archive"})
    public ResponseEntity<?> removeProductFromInventory(
            @PathVariable Long productId,
            @Valid @RequestBody ProductRemovalRequest request,
            @RequestHeader(value = "X-Admin-Action-Authorization", required = false) String authorizationToken,
            Authentication authentication
    ) {
        if (authentication == null || authentication.getName() == null
                || authentication.getName().isBlank()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(Map.of("message", "Admin authentication is required"));
        }

        if (productId == null || productId <= 0) {
            return ResponseEntity.badRequest().body(Map.of("message", "A valid product ID is required"));
        }

        // Archiving affects the product across all locations, so verify access to every
        // location currently holding an on-hand or reserved balance.
        for (Long locationId : inventoryService.getProductInventoryLocationIds(productId)) {
            ResponseEntity<?> denied = locationAccessFailure(authentication, locationId);
            if (denied != null) return denied;
        }

        try {
            authorizationService.consumeAuthorization(
                    authentication.getName(), authorizationToken, "INVENTORY_ADJUSTMENT");
        } catch (IllegalArgumentException exception) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN)
                    .body(Map.of("message", exception.getMessage()));
        }

        Admin admin = adminRepository.findByUsername(authentication.getName()).orElse(null);
        if (admin == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(Map.of("message", "Authenticated admin account was not found"));
        }

        try {
            return ResponseEntity.ok(inventoryService.removeProductFromInventory(
                    productId, request.getIdempotencyKey(), admin.getId(), request.getReason()));
        } catch (InventoryConflictException exception) {
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(Map.of("message", exception.getMessage()));
        } catch (InventoryNotFoundException exception) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .body(Map.of("message", exception.getMessage()));
        } catch (InvalidInventoryOperationException exception) {
            return ResponseEntity.badRequest()
                    .body(Map.of("message", exception.getMessage()));
        } catch (DataIntegrityViolationException exception) {
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(Map.of("message", "Inventory changed during product removal. Refresh and try again."));
        }
    }

    @PostMapping("/reconstruct-cost")
    public ResponseEntity<?> reconstructHistoricalCost(
            @RequestParam Long locationId,
            @RequestParam Long variantId,
            @RequestParam String idempotencyKey,
            @RequestParam String reason,
            @RequestHeader(value = "X-Admin-Action-Authorization", required = false) String authorizationToken,
            Authentication authentication
    ) {
        if (authentication == null || authentication.getName() == null || authentication.getName().isBlank()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(Map.of("message", "Admin authentication is required"));
        }
        ResponseEntity<?> denied = locationAccessFailure(authentication, locationId);
        if (denied != null) return denied;
        try {
            authorizationService.consumeAuthorization(authentication.getName(), authorizationToken, "INVENTORY_ADJUSTMENT");
        } catch (IllegalArgumentException exception) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(Map.of("message", exception.getMessage()));
        }
        Admin admin = adminRepository.findByUsername(authentication.getName()).orElse(null);
        if (admin == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(Map.of("message", "Authenticated admin account was not found"));
        }
        try {
            var balance = inventoryService.reconstructHistoricalCostFromLedger(
                    locationId, variantId, idempotencyKey, admin.getId(), reason
            );
            java.math.BigDecimal inventoryValue = balance.getAverageUnitCost()
                    .multiply(java.math.BigDecimal.valueOf(balance.getOnHandQuantity()))
                    .setScale(2, java.math.RoundingMode.HALF_UP);
            return ResponseEntity.ok(Map.of(
                    "balance", InventoryBalanceResponse.from(balance),
                    "averageUnitCost", balance.getAverageUnitCost(),
                    "inventoryValue", inventoryValue,
                    "costInitialized", balance.getCostInitialized(),
                    "method", "VERIFIED_MOVEMENT_LEDGER"
            ));
        } catch (DataIntegrityViolationException exception) {
            return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of(
                    "message", "Cost reconstruction conflicts with an existing operation"
            ));
        } catch (IllegalArgumentException exception) {
            return ResponseEntity.badRequest().body(Map.of("message", exception.getMessage()));
        }
    }

    @PostMapping("/opening-cost")
    public ResponseEntity<?> initializeOpeningCost(
            @Valid @RequestBody InventoryOpeningCostRequest request,
            @RequestHeader(value = "X-Admin-Action-Authorization", required = false) String authorizationToken,
            Authentication authentication
    ) {
        if (authentication == null || authentication.getName() == null || authentication.getName().isBlank()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(Map.of("message", "Admin authentication is required"));
        }
        ResponseEntity<?> denied = locationAccessFailure(authentication, request.getLocationId());
        if (denied != null) return denied;
        try {
            authorizationService.consumeAuthorization(authentication.getName(), authorizationToken, "INVENTORY_ADJUSTMENT");
        } catch (IllegalArgumentException exception) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(Map.of("message", exception.getMessage()));
        }
        Admin admin = adminRepository.findByUsername(authentication.getName()).orElse(null);
        if (admin == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(Map.of("message", "Authenticated admin account was not found"));
        }
        try {
            var balance = inventoryService.initializeOpeningCost(
                    request.getLocationId(), request.getVariantId(), request.getUnitCost(),
                    request.getIdempotencyKey(), admin.getId(), request.getReason()
            );
            java.math.BigDecimal inventoryValue = balance.getAverageUnitCost()
                    .multiply(java.math.BigDecimal.valueOf(balance.getOnHandQuantity()))
                    .setScale(2, java.math.RoundingMode.HALF_UP);
            return ResponseEntity.ok(Map.of(
                    "balance", InventoryBalanceResponse.from(balance),
                    "averageUnitCost", balance.getAverageUnitCost(),
                    "inventoryValue", inventoryValue,
                    "costInitialized", balance.getCostInitialized()
            ));
        } catch (DataIntegrityViolationException exception) {
            return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("message", "Opening-cost request conflicts with an existing operation"));
        } catch (IllegalArgumentException exception) {
            return ResponseEntity.badRequest().body(Map.of("message", exception.getMessage()));
        }
    }

    @PostMapping("/receive")
    public ResponseEntity<?> receiveStock(
            @Valid @RequestBody InventoryReceiptRequest request,
            @RequestHeader(value = "X-Admin-Action-Authorization", required = false) String authorizationToken,
            Authentication authentication
    ) {
        if (authentication == null || authentication.getName() == null
                || authentication.getName().isBlank()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(
                    Map.of("message", "Admin authentication is required")
            );
        }

        ResponseEntity<?> denied = locationAccessFailure(authentication, request.getLocationId());
        if (denied != null) return denied;

        try {
            authorizationService.consumeAuthorization(authentication.getName(), authorizationToken, "INVENTORY_RECEIPT");
        } catch (IllegalArgumentException exception) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(Map.of("message", exception.getMessage()));
        }

        Admin admin = adminRepository.findByUsername(authentication.getName())
                .orElse(null);
        if (admin == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(
                    Map.of("message", "Authenticated admin account was not found")
            );
        }

        try {
            var balance = inventoryService.receiveStockByAdminWithCost(
                    request.getLocationId(),
                    request.getVariantId(),
                    request.getQuantity(),
                    request.getIdempotencyKey(),
                    admin.getId(),
                    request.getReason().trim(),
                    null,
                    null,
                    request.getUnitCost()
            );

            return ResponseEntity.status(HttpStatus.CREATED)
                    .body(InventoryBalanceResponse.from(balance));

        } catch (DataIntegrityViolationException exception) {
            return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of(
                    "message",
                    "An inventory operation with this idempotency key conflicts with an existing operation. Verify the key and request details before retrying."
            ));
        }
    }

    private ResponseEntity<?> locationAccessFailure(Authentication authentication, Long locationId) {
        if (authentication == null || authentication.getName() == null || authentication.getName().isBlank()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(Map.of("message", "Staff authentication is required"));
        }
        try {
            locationAccessService.assertCanAccess(authentication.getName(), authenticatedRole(authentication), locationId);
            return null;
        } catch (IllegalArgumentException exception) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(Map.of(
                    "message", exception.getMessage() == null
                            ? "You are not assigned to this inventory location"
                            : exception.getMessage()
            ));
        }
    }

    private String authenticatedRole(Authentication authentication) {
        return authentication.getAuthorities().stream()
                .map(GrantedAuthority::getAuthority)
                .filter(authority -> authority.startsWith("ROLE_"))
                .map(authority -> authority.substring(5))
                .findFirst()
                .orElse("CASHIER");
    }
}
