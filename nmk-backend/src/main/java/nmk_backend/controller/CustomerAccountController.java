package nmk_backend.controller;

import nmk_backend.service.CustomerAccountService;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping("/api/admin/online-customer-accounts")
public class CustomerAccountController {
    private final CustomerAccountService customerAccountService;

    public CustomerAccountController(CustomerAccountService customerAccountService) {
        this.customerAccountService = customerAccountService;
    }

    @GetMapping
    public ResponseEntity<?> getCustomers(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "50") int size) {
        if (page < 0 || size < 1 || size > 100) {
            return ResponseEntity.badRequest().body(Map.of(
                    "message", "Page must be non-negative and size must be between 1 and 100."
            ));
        }
        return ResponseEntity.ok(customerAccountService.getOnlineCustomers(PageRequest.of(
                page, size, Sort.by(Sort.Order.desc("lastPurchase"), Sort.Order.asc("customerKey"))
        )));
    }

    @GetMapping("/{customerKey}/history")
    public ResponseEntity<?> getCustomerHistory(
            @PathVariable String customerKey,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "25") int size) {
        if (page < 0 || size < 1 || size > 100) {
            return ResponseEntity.badRequest().body(Map.of(
                    "message", "Page must be non-negative and size must be between 1 and 100."
            ));
        }
        try {
            return ResponseEntity.ok(customerAccountService.getOnlinePurchaseHistory(
                    customerKey, PageRequest.of(page, size)
            ));
        } catch (IllegalArgumentException exception) {
            return ResponseEntity.badRequest().body(Map.of("message", exception.getMessage()));
        }
    }
}
