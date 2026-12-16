package nmk_backend.controller;

import nmk_backend.service.PosDeliveryOrderService;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.Map;
import java.util.Objects;

@RestController
@RequestMapping("/api/admin/pos")
public class PosDeliveryOrderController {
    private final PosDeliveryOrderService service;
    public PosDeliveryOrderController(PosDeliveryOrderService service) { this.service = service; }

    @GetMapping("/delivery-orders")
    public ResponseEntity<?> list(@RequestParam Long locationId,
            @RequestParam(defaultValue = "ALL") String status,
            @RequestParam(defaultValue = "") String search, Authentication auth) {
        try {
            return ResponseEntity.ok(service.list(locationId, status, search, auth.getName(), role(auth)));
        } catch (IllegalArgumentException ex) {
            return ResponseEntity.badRequest().body(Map.of("message", ex.getMessage()));
        }
    }

    @GetMapping("/delivery-orders/customer-activity")
    public ResponseEntity<?> customerActivity(@RequestParam Long locationId,
            @RequestParam(defaultValue = "month") String period,
            @RequestParam(defaultValue = "") String search, Authentication auth) {
        try {
            return ResponseEntity.ok(service.customerActivity(locationId, period, search, auth.getName(), role(auth)));
        } catch (IllegalArgumentException ex) {
            return ResponseEntity.badRequest().body(Map.of("message", ex.getMessage()));
        }
    }

    @GetMapping("/delivery-orders/customer-activity/{customerKey}")
    public ResponseEntity<?> customerActivityDetails(@RequestParam Long locationId,
            @PathVariable String customerKey, Authentication auth) {
        try {
            return ResponseEntity.ok(service.customerActivityDetails(locationId, customerKey, auth.getName(), role(auth)));
        } catch (IllegalArgumentException ex) {
            return ResponseEntity.badRequest().body(Map.of("message", ex.getMessage()));
        }
    }

    @PatchMapping("/delivery-orders/{id}/status")
    public ResponseEntity<?> status(@PathVariable Long id, @RequestBody Map<String,Object> body,
                                    Authentication auth) {
        try {
            return ResponseEntity.ok(service.updateStatus(id, Objects.toString(body.get("status"), ""),
                    auth.getName(), role(auth)));
        } catch (IllegalArgumentException ex) {
            return ResponseEntity.badRequest().body(Map.of("message", ex.getMessage()));
        }
    }

    @PostMapping("/sales/{saleId}/payments")
    public ResponseEntity<?> payment(@PathVariable Long saleId, @RequestBody Map<String,Object> body,
                                      Authentication auth) {
        try {
            return ResponseEntity.ok(service.recordPayment(saleId, body, auth.getName(), role(auth)));
        } catch (IllegalArgumentException ex) {
            return ResponseEntity.badRequest().body(Map.of("message", ex.getMessage()));
        }
    }

    private String role(Authentication auth) {
        return auth.getAuthorities().stream().map(a -> a.getAuthority())
                .filter(a -> a.startsWith("ROLE_")).map(a -> a.substring(5))
                .findFirst().orElse("CASHIER");
    }
}
