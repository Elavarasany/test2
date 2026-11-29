package nmk_backend.controller;

import jakarta.validation.Valid;
import nmk_backend.dto.StockCountLineRequest;
import nmk_backend.dto.StockCountStartRequest;
import nmk_backend.service.StockCountService;
import nmk_backend.service.AdminActionAuthorizationService;
import nmk_backend.service.AdminLocationAccessService;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping("/api/admin/inventory/stock-counts")
public class StockCountController {

    private final StockCountService stockCountService;
    private final AdminActionAuthorizationService authorizationService;
    private final AdminLocationAccessService locationAccessService;

    public StockCountController(
            StockCountService stockCountService,
            AdminActionAuthorizationService authorizationService,
            AdminLocationAccessService locationAccessService
    ) {
        this.stockCountService = stockCountService;
        this.authorizationService = authorizationService;
        this.locationAccessService = locationAccessService;
    }

    @GetMapping("/current")
    public ResponseEntity<?> getCurrent(
            @RequestParam Long locationId,
            Authentication authentication
    ) {
        ResponseEntity<?> denied = locationAccessFailure(authentication, locationId);
        if (denied != null) return denied;
        try {
            return ResponseEntity.ok(stockCountService.getCurrent(locationId));
        } catch (IllegalArgumentException exception) {
            return ResponseEntity.badRequest().body(Map.of("message", exception.getMessage()));
        }
    }

    @GetMapping("/{sessionId}")
    public ResponseEntity<?> getSession(
            @PathVariable Long sessionId,
            Authentication authentication
    ) {
        try {
            var session = stockCountService.getSession(sessionId);
            ResponseEntity<?> denied = locationAccessFailure(authentication, session.locationId());
            if (denied != null) return denied;
            return ResponseEntity.ok(session);
        } catch (IllegalArgumentException exception) {
            return ResponseEntity.badRequest().body(Map.of("message", exception.getMessage()));
        }
    }

    @PostMapping("/start")
    public ResponseEntity<?> start(
            @Valid @RequestBody StockCountStartRequest request,
            Authentication authentication
    ) {
        ResponseEntity<?> denied = locationAccessFailure(authentication, request.locationId());
        if (denied != null) return denied;
        try {
            return ResponseEntity.status(HttpStatus.CREATED).body(
                    stockCountService.start(request, authentication.getName())
            );
        } catch (IllegalArgumentException exception) {
            return ResponseEntity.badRequest().body(Map.of("message", exception.getMessage()));
        }
    }

    @PatchMapping("/{sessionId}/lines/{lineId}")
    public ResponseEntity<?> recordCount(
            @PathVariable Long sessionId,
            @PathVariable Long lineId,
            @Valid @RequestBody StockCountLineRequest request,
            Authentication authentication
    ) {
        try {
            var session = stockCountService.getSession(sessionId);
            ResponseEntity<?> denied = locationAccessFailure(authentication, session.locationId());
            if (denied != null) return denied;
            return ResponseEntity.ok(stockCountService.recordCount(
                    sessionId, lineId, request, authentication.getName()
            ));
        } catch (IllegalArgumentException exception) {
            return ResponseEntity.badRequest().body(Map.of("message", exception.getMessage()));
        }
    }

    @PostMapping("/{sessionId}/submit")
    public ResponseEntity<?> submit(
            @PathVariable Long sessionId,
            Authentication authentication
    ) {
        try {
            var session = stockCountService.getSession(sessionId);
            ResponseEntity<?> denied = locationAccessFailure(authentication, session.locationId());
            if (denied != null) return denied;
            return ResponseEntity.ok(stockCountService.submit(sessionId, authentication.getName()));
        } catch (IllegalArgumentException exception) {
            return ResponseEntity.badRequest().body(Map.of("message", exception.getMessage()));
        }
    }

    @PostMapping("/{sessionId}/post")
    public ResponseEntity<?> post(
            @PathVariable Long sessionId,
            @RequestHeader(value = "X-Admin-Action-Authorization", required = false) String authorizationToken,
            Authentication authentication
    ) {
        if (authorizationToken == null || authorizationToken.isBlank()) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN)
                    .body(Map.of("message", "Fresh password authorization is required"));
        }
        try {
            var session = stockCountService.getSession(sessionId);
            ResponseEntity<?> denied = locationAccessFailure(authentication, session.locationId());
            if (denied != null) return denied;
            authorizationService.consumeAuthorization(authentication.getName(), authorizationToken, "STOCK_COUNT_POST");
        } catch (IllegalArgumentException exception) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(Map.of("message", exception.getMessage()));
        }
        try {
            return ResponseEntity.ok(stockCountService.post(sessionId, authentication.getName()));
        } catch (IllegalArgumentException exception) {
            return ResponseEntity.badRequest().body(Map.of("message", exception.getMessage()));
        }
    }

    @PostMapping("/{sessionId}/cancel")
    public ResponseEntity<?> cancel(
            @PathVariable Long sessionId,
            @RequestHeader(value = "X-Admin-Action-Authorization", required = false) String authorizationToken,
            Authentication authentication
    ) {
        if (authorizationToken == null || authorizationToken.isBlank()) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN)
                    .body(Map.of("message", "Fresh password authorization is required"));
        }
        try {
            var session = stockCountService.getSession(sessionId);
            ResponseEntity<?> denied = locationAccessFailure(authentication, session.locationId());
            if (denied != null) return denied;
            authorizationService.consumeAuthorization(authentication.getName(), authorizationToken, "STOCK_COUNT_CANCEL");
        } catch (IllegalArgumentException exception) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(Map.of("message", exception.getMessage()));
        }
        try {
            return ResponseEntity.ok(stockCountService.cancel(sessionId, authentication.getName()));
        } catch (IllegalArgumentException exception) {
            return ResponseEntity.badRequest().body(Map.of("message", exception.getMessage()));
        }
    }

    private ResponseEntity<?> locationAccessFailure(Authentication authentication, Long locationId) {
        if (authentication == null || authentication.getName() == null || authentication.getName().isBlank()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(Map.of("message", "Staff authentication is required"));
        }
        String role = authentication.getAuthorities().stream()
                .map(GrantedAuthority::getAuthority)
                .filter(authority -> authority.startsWith("ROLE_"))
                .map(authority -> authority.substring(5))
                .findFirst().orElse("CASHIER");
        try {
            locationAccessService.assertCanAccess(authentication.getName(), role, locationId);
            return null;
        } catch (IllegalArgumentException exception) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(Map.of(
                    "message", exception.getMessage() == null
                            ? "You are not assigned to this inventory location"
                            : exception.getMessage()
            ));
        }
    }
}
