package nmk_backend.controller;

import nmk_backend.service.DirectSupplierReturnService;
import nmk_backend.service.AdminActionAuthorizationService;
import nmk_backend.service.AdminLocationAccessService;
import org.springframework.http.*;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import java.util.Map;

@RestController
@RequestMapping("/api/admin/procurement/direct-returns")
public class DirectSupplierReturnController {
    private final DirectSupplierReturnService returns;
    private final AdminActionAuthorizationService authorization;
    private final AdminLocationAccessService locations;

    public DirectSupplierReturnController(DirectSupplierReturnService returns,
            AdminActionAuthorizationService authorization, AdminLocationAccessService locations) {
        this.returns = returns; this.authorization = authorization; this.locations = locations;
    }

    @PostMapping
    public ResponseEntity<?> create(@RequestBody Map<String,Object> request,
            @RequestHeader(value="X-Admin-Action-Authorization", required=false) String token,
            Authentication authentication) {
        try {
            Object raw = request.get("directGoodsReceiptId");
            if (raw == null) throw new IllegalArgumentException("A direct GRN is required");
            // Resolve the GRN's location through its detail record after creation validation.
            authorization.consumeAuthorization(authentication.getName(), token, "SUPPLIER_RETURN");
            Map<String,Object> result = returns.create(request, authentication.getName());
            locations.assertCanAccess(authentication.getName(), role(authentication),
                    ((Number)result.get("locationId")).longValue());
            return ResponseEntity.status(HttpStatus.CREATED).body(result);
        } catch (IllegalArgumentException e) {
            return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(Map.of("message", message(e)));
        }
    }

    @GetMapping
    public ResponseEntity<?> list(@RequestParam Long locationId, Authentication authentication) {
        try {
            locations.assertCanAccess(authentication.getName(), role(authentication), locationId);
            return ResponseEntity.ok(returns.list(locationId));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("message", message(e)));
        }
    }

    @GetMapping("/{id}")
    public ResponseEntity<?> detail(@PathVariable Long id, Authentication authentication) {
        try {
            Map<String,Object> result = returns.detail(id);
            locations.assertCanAccess(authentication.getName(), role(authentication),
                    ((Number)result.get("locationId")).longValue());
            return ResponseEntity.ok(result);
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("message", message(e)));
        }
    }

    private String role(Authentication auth) {
        return auth.getAuthorities().stream().map(a -> a.getAuthority())
                .filter(a -> a.startsWith("ROLE_")).map(a -> a.substring(5)).findFirst().orElse("CASHIER");
    }
    private String message(Exception e) { return e.getMessage() == null ? "Invalid supplier return" : e.getMessage(); }
}