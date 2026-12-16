package nmk_backend.controller;

import nmk_backend.service.PosReportService;
import nmk_backend.service.PosShiftService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;

import java.time.LocalDate;
import java.util.Map;

@RestController
@RequestMapping("/api/admin/pos/reports")
public class PosReportController {

    private final PosReportService reportService;
    private final PosShiftService shiftService;

    public PosReportController(PosReportService reportService, PosShiftService shiftService) {
        this.reportService = reportService;
        this.shiftService = shiftService;
    }

    @GetMapping("/inventory")
    public ResponseEntity<?> getInventoryReport(@RequestParam Long locationId, Authentication authentication) {
        try {
            return ResponseEntity.ok(reportService.getInventoryReport(locationId, authentication.getName(), role(authentication)));
        } catch (IllegalArgumentException exception) {
            return ResponseEntity.badRequest().body(Map.of(
                    "message", exception.getMessage() == null ? "Invalid inventory report request" : exception.getMessage()
            ));
        }
    }

    @GetMapping("/inventory/entries")
    public ResponseEntity<?> getInventoryReportEntries(
            @RequestParam Long locationId,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "50") int size,
            Authentication authentication
    ) {
        try {
            return ResponseEntity.ok(reportService.getInventoryReportEntries(
                    locationId, page, size, authentication.getName(), role(authentication)
            ));
        } catch (IllegalArgumentException exception) {
            return ResponseEntity.badRequest().body(Map.of(
                    "message", exception.getMessage() == null ? "Invalid inventory report request" : exception.getMessage()
            ));
        }
    }

    @GetMapping("/cash-reconciliation")
    public ResponseEntity<?> getDailyCashReconciliation(
            @RequestParam Long locationId,
            @RequestParam LocalDate date,
            Authentication authentication
    ) {
        try {
            return ResponseEntity.ok(shiftService.getDailyCashReconciliation(
                    locationId, date, authentication.getName(), role(authentication)
            ));
        } catch (IllegalArgumentException exception) {
            return ResponseEntity.badRequest().body(Map.of(
                    "message", exception.getMessage() == null
                            ? "Invalid cash reconciliation request" : exception.getMessage()
            ));
        }
    }

    @GetMapping("/sales")
    public ResponseEntity<?> getSalesReport(
            @RequestParam Long locationId,
            @RequestParam LocalDate from,
            @RequestParam LocalDate to,
            Authentication authentication
    ) {
        try {
            return ResponseEntity.ok(reportService.getSalesReport(locationId, from, to, authentication.getName(), role(authentication)));
        } catch (IllegalArgumentException exception) {
            return ResponseEntity.badRequest().body(Map.of(
                    "message", exception.getMessage() == null ? "Invalid report request" : exception.getMessage()
            ));
        }
    }
    @GetMapping("/sales-analytics")
    public ResponseEntity<?> getSalesAnalyticsExtras(
            @RequestParam Long locationId,
            @RequestParam LocalDate from,
            @RequestParam LocalDate to,
            Authentication authentication
    ) {
        try {
            return ResponseEntity.ok(reportService.getSalesAnalyticsExtras(
                    locationId, from, to, authentication.getName(), role(authentication)
            ));
        } catch (IllegalArgumentException exception) {
            return ResponseEntity.badRequest().body(Map.of(
                    "message", exception.getMessage() == null ? "Invalid sales analytics request" : exception.getMessage()
            ));
        }
    }

    @GetMapping("/inventory-analytics")
    public ResponseEntity<?> getInventoryAnalytics(
            @RequestParam Long locationId,
            @RequestParam LocalDate from,
            @RequestParam LocalDate to,
            @RequestParam(defaultValue = "daily") String period,
            Authentication authentication
    ) {
        try {
            return ResponseEntity.ok(reportService.getInventoryAnalytics(
                    locationId, from, to, period, authentication.getName(), role(authentication)
            ));
        } catch (IllegalArgumentException exception) {
            return ResponseEntity.badRequest().body(Map.of(
                    "message", exception.getMessage() == null
                            ? "Invalid inventory analytics request" : exception.getMessage()
            ));
        }
    }

    @GetMapping("/customer-analytics")
    public ResponseEntity<?> getCustomerAnalytics(
            @RequestParam Long locationId,
            @RequestParam LocalDate from,
            @RequestParam LocalDate to,
            Authentication authentication
    ) {
        try {
            return ResponseEntity.ok(reportService.getCustomerAnalytics(
                    locationId, from, to, authentication.getName(), role(authentication)
            ));
        } catch (IllegalArgumentException exception) {
            return ResponseEntity.badRequest().body(Map.of(
                    "message", exception.getMessage() == null ? "Invalid customer analytics request" : exception.getMessage()
            ));
        }
    }

    @GetMapping("/customers")
    public ResponseEntity<?> getCustomerSummary(
            @RequestParam Long locationId,
            @RequestParam LocalDate from,
            @RequestParam LocalDate to,
            Authentication authentication
    ) {
        try {
            return ResponseEntity.ok(reportService.getCustomerSummary(
                    locationId, from, to, authentication.getName(), role(authentication)
            ));
        } catch (IllegalArgumentException exception) {
            return ResponseEntity.badRequest().body(Map.of(
                    "message", exception.getMessage() == null ? "Invalid customer summary request" : exception.getMessage()
            ));
        }
    }

    @GetMapping("/costing")
    public ResponseEntity<?> getCostingReport(
            @RequestParam Long locationId,
            @RequestParam LocalDate from,
            @RequestParam LocalDate to,
            Authentication authentication
    ) {
        try {
            return ResponseEntity.ok(reportService.getCostingReport(
                    locationId, from, to, authentication.getName(), role(authentication)
            ));
        } catch (IllegalArgumentException exception) {
            return ResponseEntity.badRequest().body(Map.of(
                    "message", exception.getMessage() == null ? "Invalid costing report request" : exception.getMessage()
            ));
        }
    }



    @GetMapping("/financial-reports")
    public ResponseEntity<?> getFinancialReports(
            @RequestParam Long locationId,
            @RequestParam LocalDate from,
            @RequestParam LocalDate to,
            Authentication authentication
    ) {
        try {
            return ResponseEntity.ok(reportService.getFinancialReports(
                    locationId, from, to, authentication.getName(), role(authentication)
            ));
        } catch (IllegalArgumentException exception) {
            return ResponseEntity.badRequest().body(Map.of(
                    "message", exception.getMessage() == null ? "Invalid financial report request" : exception.getMessage()
            ));
        }
    }

    @PostMapping("/operating-expenses")
    public ResponseEntity<?> recordOperatingExpense(
            @RequestBody Map<String,Object> request,
            Authentication authentication
    ) {
        try {
            Long locationId=request.get("locationId")==null?null:Long.valueOf(String.valueOf(request.get("locationId")));
            java.math.BigDecimal amount=request.get("amount")==null?null:new java.math.BigDecimal(String.valueOf(request.get("amount")));
            LocalDate expenseDate=request.get("expenseDate")==null?null:LocalDate.parse(String.valueOf(request.get("expenseDate")));
            return ResponseEntity.ok(reportService.recordOperatingExpense(
                    locationId,
                    String.valueOf(request.getOrDefault("item","")),
                    String.valueOf(request.getOrDefault("category","")),
                    String.valueOf(request.getOrDefault("paymentMode","")),
                    amount,expenseDate,
                    String.valueOf(request.getOrDefault("notes","")),
                    String.valueOf(request.getOrDefault("idempotencyKey","")),
                    authentication.getName(),role(authentication)
            ));
        } catch (IllegalArgumentException exception) {
            return ResponseEntity.badRequest().body(Map.of(
                    "message",exception.getMessage()==null?"Invalid operating expense":exception.getMessage()
            ));
        }
    }

    @GetMapping("/wastage-analytics")
    public ResponseEntity<?> getWastageAnalytics(
            @RequestParam Long locationId,
            @RequestParam LocalDate from,
            @RequestParam LocalDate to,
            Authentication authentication
    ) {
        try {
            return ResponseEntity.ok(reportService.getWastageAnalytics(
                    locationId, from, to, authentication.getName(), role(authentication)
            ));
        } catch (IllegalArgumentException exception) {
            return ResponseEntity.badRequest().body(Map.of(
                    "message", exception.getMessage() == null ? "Invalid wastage report request" : exception.getMessage()
            ));
        }
    }

    @PostMapping("/wastage")
    public ResponseEntity<?> recordWastage(
            @RequestBody Map<String, Object> request,
            Authentication authentication
    ) {
        try {
            Long locationId = request.get("locationId") == null ? null
                    : Long.valueOf(String.valueOf(request.get("locationId")));
            Long variantId = request.get("variantId") == null ? null
                    : Long.valueOf(String.valueOf(request.get("variantId")));
            Integer quantity = request.get("quantity") == null ? null
                    : Integer.valueOf(String.valueOf(request.get("quantity")));
            return ResponseEntity.ok(reportService.recordWastage(
                    locationId, variantId, quantity,
                    String.valueOf(request.getOrDefault("reasonCode", "")),
                    String.valueOf(request.getOrDefault("reasonDetail", "")),
                    String.valueOf(request.getOrDefault("idempotencyKey", "")),
                    authentication.getName(), role(authentication)
            ));
        } catch (IllegalArgumentException exception) {
            return ResponseEntity.badRequest().body(Map.of(
                    "message", exception.getMessage() == null ? "Invalid wastage entry" : exception.getMessage()
            ));
        }
    }

    private String role(Authentication authentication) {
        return authentication.getAuthorities().stream().map(GrantedAuthority::getAuthority)
                .filter(value -> value.startsWith("ROLE_")).map(value -> value.substring(5))
                .findFirst().orElse("CASHIER");
    }
}