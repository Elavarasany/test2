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
        this.returns = returns;
        this.authorization = authorization;
        this.locations = locations;
    }

    @PostMapping
    public ResponseEntity<?> create(@RequestBody Map<String,Object> request,
            @RequestHeader(value = "X-Admin-Action-Authorization", required = false) String token,
            Authentication authentication) {
        final long receiptId;
        final Long locationId;
        try {
            Object raw = request.get("directGoodsReceiptId");
            if (raw == null) throw new IllegalArgumentException("A direct GRN is required");
            receiptId = Long.parseLong(String.valueOf(raw));
            locationId = returns.getReceiptLocation(receiptId);
        } catch (IllegalArgumentException invalid) {
            return badRequest(message(invalid));
        }
        ResponseEntity<?> denied = locationDenied(authentication, locationId);
        if (denied != null) return denied;
        try {
            authorization.consumeAuthorization(authentication.getName(), token, "SUPPLIER_RETURN");
        } catch (IllegalArgumentException unauthorized) {
            return forbidden(message(unauthorized));
        }
        try {
            return ResponseEntity.status(HttpStatus.CREATED).body(returns.create(request, authentication.getName()));
        } catch (IllegalArgumentException invalid) {
            return badRequest(message(invalid));
        }
    }

    @GetMapping
    public ResponseEntity<?> list(@RequestParam Long locationId, Authentication authentication) {
        ResponseEntity<?> denied = locationDenied(authentication, locationId);
        if (denied != null) return denied;
        try {
            return ResponseEntity.ok(returns.list(locationId));
        } catch (IllegalArgumentException invalid) {
            return badRequest(message(invalid));
        }
    }

    @GetMapping("/{id}")
    public ResponseEntity<?> detail(@PathVariable Long id, Authentication authentication) {
        final Map<String,Object> result;
        try {
            result = returns.detail(id);
        } catch (IllegalArgumentException missing) {
            return badRequest(message(missing));
        }
        ResponseEntity<?> denied = locationDenied(authentication,
                ((Number) result.get("locationId")).longValue());
        return denied == null ? ResponseEntity.ok(result) : denied;
    }

    private ResponseEntity<?> locationDenied(Authentication auth, Long locationId) {
        try {
            locations.assertCanAccess(auth.getName(), role(auth), locationId);
            return null;
        } catch (IllegalArgumentException denied) {
            return forbidden(message(denied));
        }
    }

    private String role(Authentication auth) {
        return auth.getAuthorities().stream().map(a -> a.getAuthority())
                .filter(a -> a.startsWith("ROLE_")).map(a -> a.substring(5))
                .findFirst().orElse("CASHIER");
    }

    private ResponseEntity<?> badRequest(String message) {
        return ResponseEntity.badRequest().body(Map.of("message", message));
    }

    private ResponseEntity<?> forbidden(String message) {
        return ResponseEntity.status(HttpStatus.FORBIDDEN).body(Map.of("message", message));
    }

    private String message(Exception error) {
        return error.getMessage() == null ? "Invalid supplier return" : error.getMessage();
    }
}
