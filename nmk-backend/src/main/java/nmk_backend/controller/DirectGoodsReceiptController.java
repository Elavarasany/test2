package nmk_backend.controller;

import nmk_backend.service.*;
import org.springframework.http.*;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import java.util.Map;

@RestController
@RequestMapping("/api/admin/procurement/direct-receipts")
public class DirectGoodsReceiptController {
    private final DirectGoodsReceiptService service;
    private final AdminActionAuthorizationService authz;
    private final AdminLocationAccessService access;

    public DirectGoodsReceiptController(DirectGoodsReceiptService service,
            AdminActionAuthorizationService authz, AdminLocationAccessService access) {
        this.service = service;
        this.authz = authz;
        this.access = access;
    }

    @PostMapping
    public ResponseEntity<?> create(@RequestBody Map<String,Object> body, Authentication auth) {
        final long locationId;
        try {
            locationId = Long.parseLong(String.valueOf(body.get("locationId")));
        } catch (RuntimeException invalidLocation) {
            return badRequest(invalidLocation.getMessage() == null ? "A valid locationId is required" : invalidLocation.getMessage());
        }
        ResponseEntity<?> denied = locationDenied(auth, locationId);
        if (denied != null) return denied;
        try {
            return ResponseEntity.status(HttpStatus.CREATED).body(service.create(body, auth.getName()));
        } catch (IllegalArgumentException invalid) {
            return badRequest(message(invalid));
        }
    }

    @GetMapping
    public ResponseEntity<?> list(@RequestParam Long locationId, Authentication auth) {
        ResponseEntity<?> denied = locationDenied(auth, locationId);
        if (denied != null) return denied;
        try {
            return ResponseEntity.ok(service.list(locationId));
        } catch (IllegalArgumentException invalid) {
            return badRequest(message(invalid));
        }
    }

    @GetMapping("/report")
    public ResponseEntity<?> report(@RequestParam Long locationId,
            @RequestParam java.time.LocalDate from, @RequestParam java.time.LocalDate to,
            Authentication auth) {
        ResponseEntity<?> denied = locationDenied(auth, locationId);
        if (denied != null) return denied;
        try {
            return ResponseEntity.ok(service.report(locationId, from, to));
        } catch (IllegalArgumentException invalid) {
            return badRequest(message(invalid));
        }
    }

    @GetMapping("/{id}")
    public ResponseEntity<?> detail(@PathVariable Long id, Authentication auth) {
        final Map<String,Object> detail;
        try {
            detail = service.detail(id);
        } catch (IllegalArgumentException missing) {
            return badRequest(message(missing));
        }
        ResponseEntity<?> denied = locationDenied(auth, ((Number) detail.get("locationId")).longValue());
        return denied == null ? ResponseEntity.ok(detail) : denied;
    }

    @PostMapping("/{id}/cancel")
    public ResponseEntity<?> cancel(@PathVariable Long id,
            @RequestHeader(value = "X-Admin-Action-Authorization", required = false) String token,
            Authentication auth) {
        final Map<String,Object> draft;
        try {
            draft = service.detail(id);
        } catch (IllegalArgumentException missing) {
            return badRequest(message(missing));
        }
        ResponseEntity<?> denied = locationDenied(auth, ((Number) draft.get("locationId")).longValue());
        if (denied != null) return denied;
        try {
            authz.consumeAuthorization(auth.getName(), token, "GOODS_RECEIPT");
        } catch (IllegalArgumentException unauthorized) {
            return forbidden(message(unauthorized));
        }
        try {
            return ResponseEntity.ok(service.cancel(id, auth.getName()));
        } catch (IllegalArgumentException invalidTransition) {
            return badRequest(message(invalidTransition));
        }
    }

    @PostMapping("/{id}/confirm")
    public ResponseEntity<?> confirm(@PathVariable Long id,
            @RequestHeader(value = "X-Admin-Action-Authorization", required = false) String token,
            Authentication auth) {
        final Map<String,Object> draft;
        try {
            draft = service.detail(id);
        } catch (IllegalArgumentException missing) {
            return badRequest(message(missing));
        }
        ResponseEntity<?> denied = locationDenied(auth, ((Number) draft.get("locationId")).longValue());
        if (denied != null) return denied;
        try {
            authz.consumeAuthorization(auth.getName(), token, "GOODS_RECEIPT");
        } catch (IllegalArgumentException unauthorized) {
            return forbidden(message(unauthorized));
        }
        try {
            return ResponseEntity.ok(service.confirm(id, auth.getName()));
        } catch (IllegalArgumentException invalidTransition) {
            return badRequest(message(invalidTransition));
        }
    }

    private ResponseEntity<?> locationDenied(Authentication auth, Long locationId) {
        try {
            access.assertCanAccess(auth.getName(), role(auth), locationId);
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
        return error.getMessage() == null ? "Invalid goods receipt" : error.getMessage();
    }
}
