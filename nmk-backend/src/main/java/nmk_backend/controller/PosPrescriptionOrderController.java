package nmk_backend.controller;

import nmk_backend.dto.PosSaleResponse;
import nmk_backend.service.PosPrescriptionOrderService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/admin/pos/prescription-orders")
public class PosPrescriptionOrderController {
    private final PosPrescriptionOrderService service;

    public PosPrescriptionOrderController(PosPrescriptionOrderService service) {
        this.service = service;
    }

    @GetMapping
    public ResponseEntity<?> list(
            @RequestParam Long locationId,
            @RequestParam(defaultValue = "ALL") String status,
            @RequestParam(required = false) String search,
            Authentication authentication) {
        return ResponseEntity.ok(service.list(locationId, status, search,
                authentication.getName(), role(authentication)));
    }

    @GetMapping("/{id}")
    public ResponseEntity<?> get(@PathVariable Long id, Authentication authentication) {
        if (id == null || id <= 0) return ResponseEntity.badRequest().body(Map.of("message", "A valid order ID is required."));
        return ResponseEntity.ok(service.get(id, authentication.getName(), role(authentication)));
    }

    @PostMapping
    public ResponseEntity<?> create(@RequestBody Map<String,Object> body, Authentication authentication) {
        return ResponseEntity.status(HttpStatus.CREATED).body(service.create(body,
                authentication.getName(), role(authentication)));
    }

    @PostMapping("/{id}/payments")
    public ResponseEntity<?> addAdvance(@PathVariable Long id, @RequestBody Map<String,Object> body,
                                        Authentication authentication) {
        Object shift = body.get("shiftId");
        if (shift == null) return ResponseEntity.badRequest().body(Map.of("message", "An open shift is required to record an advance."));
        return ResponseEntity.ok(service.addAdvance(id, body, Long.valueOf(shift.toString()),
                authentication.getName(), role(authentication)));
    }

    @PostMapping("/{id}/ready")
    public ResponseEntity<?> ready(@PathVariable Long id, Authentication authentication) {
        return ResponseEntity.ok(service.markReady(id, authentication.getName(), role(authentication)));
    }

    @PostMapping("/{id}/cancel")
    public ResponseEntity<?> cancel(@PathVariable Long id, @RequestBody Map<String,Object> body,
                                    Authentication authentication) {
        String reason = body.get("reason") == null ? "" : body.get("reason").toString();
        Long shiftId = body.get("shiftId") == null ? null : Long.valueOf(body.get("shiftId").toString());
        return ResponseEntity.ok(service.cancel(id, reason, shiftId,
                authentication.getName(), role(authentication)));
    }

    @PostMapping("/{id}/deliver")
    public ResponseEntity<?> deliver(@PathVariable Long id, @RequestBody Map<String,Object> body,
                                     Authentication authentication) {
        Object shift = body.get("shiftId");
        if (shift == null) return ResponseEntity.badRequest().body(Map.of("message", "An open shift is required to complete delivery."));
        List<Map<String,Object>> payments = body.get("payments") instanceof List<?> list
                ? (List<Map<String,Object>>) (List<?>) list : List.of();
        PosSaleResponse sale = service.deliver(id, Long.valueOf(shift.toString()), payments,
                authentication.getName(), role(authentication));
        return ResponseEntity.ok(Map.of("orderId", id, "status", "DELIVERED", "sale", sale));
    }

    private String role(Authentication authentication) {
        return authentication.getAuthorities().stream()
                .map(a -> a.getAuthority())
                .filter(a -> a.startsWith("ROLE_"))
                .map(a -> a.substring(5))
                .findFirst().orElse("CASHIER");
    }
}
