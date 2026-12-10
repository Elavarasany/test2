package nmk_backend.controller;

import nmk_backend.entity.Customer;
import nmk_backend.entity.Order;
import nmk_backend.entity.PosSale;
import nmk_backend.repository.CustomerRepository;
import nmk_backend.repository.OrderRepository;
import nmk_backend.repository.PosSaleRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/admin/customer-accounts")
public class AdminCustomerAccountController {
    private final CustomerRepository customers;
    private final OrderRepository orders;
    private final PosSaleRepository sales;

    public AdminCustomerAccountController(CustomerRepository customers,
                                          OrderRepository orders,
                                          PosSaleRepository sales) {
        this.customers = customers;
        this.orders = orders;
        this.sales = sales;
    }

    @GetMapping
    @Transactional(readOnly = true)
    public ResponseEntity<?> list(@RequestParam(defaultValue = "") String search,
                                  @RequestParam(defaultValue = "0") int page,
                                  @RequestParam(defaultValue = "50") int size) {
        if (page < 0 || size < 1 || size > 100) {
            return ResponseEntity.badRequest().body(Map.of("message", "Invalid page or size"));
        }

        PageRequest pageable = PageRequest.of(
                page, size, Sort.by(Sort.Direction.DESC, "updatedAt"));
        String term = search == null ? "" : search.trim();

        Page<Customer> result;
        if (term.isEmpty()) {
            result = customers.findAll(pageable);
        } else {
            result = customers.findAllByNameContainingIgnoreCaseOrMobileNumberContainingIgnoreCaseOrEmailContainingIgnoreCase(
                    term, term, term, pageable);
        }

        return ResponseEntity.ok(result.map(this::summary));
    }

    @GetMapping("/{customerId}/history")
    @Transactional(readOnly = true)
    public ResponseEntity<?> history(@PathVariable Long customerId) {
        Customer customer = customers.findById(customerId).orElse(null);
        if (customer == null) {
            return ResponseEntity.notFound().build();
        }

        List<Map<String, Object>> history = new ArrayList<>();
        for (Order order : orders.findByCustomer_IdOrderByOrderDateDesc(customerId)) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("id", order.getId());
            row.put("channel", "ONLINE");
            row.put("reference", "ORD-" + order.getId());
            row.put("date", order.getOrderDate());
            row.put("status", order.getOrderStatus());
            row.put("paymentStatus", order.getPaymentStatus());
            row.put("total", order.getTotalAmount());
            history.add(row);
        }

        for (PosSale sale : sales.findByCustomer_IdOrderByCreatedAtDesc(customerId)) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("id", sale.getId());
            row.put("channel", "IN_STORE");
            row.put("reference", sale.getInvoiceNumber());
            row.put("date", sale.getCreatedAt());
            row.put("status", sale.getStatus());
            row.put("paymentStatus", sale.getBalanceDue() != null
                    && sale.getBalanceDue().compareTo(BigDecimal.ZERO) > 0 ? "PARTIALLY_PAID" : "PAID");
            row.put("total", sale.getGrandTotal());
            history.add(row);
        }

        history.sort(Comparator.comparing(
                (Map<String, Object> row) -> (java.time.LocalDateTime) row.get("date"),
                Comparator.nullsLast(Comparator.reverseOrder())));

        return ResponseEntity.ok(Map.of("customer", summary(customer), "history", history));
    }

    private Map<String, Object> summary(Customer customer) {
        long onlineCount = orders.countByCustomer_Id(customer.getId());
        long storeCount = sales.countByCustomer_Id(customer.getId());
        BigDecimal spent = BigDecimal.ZERO;

        for (Order order : orders.findByCustomer_IdOrderByOrderDateDesc(customer.getId())) {
            if ("PAID".equalsIgnoreCase(order.getPaymentStatus()) && order.getTotalAmount() != null) {
                spent = spent.add(order.getTotalAmount());
            }
        }

        for (PosSale sale : sales.findByCustomer_IdOrderByCreatedAtDesc(customer.getId())) {
            if ("COMPLETED".equalsIgnoreCase(sale.getStatus()) && sale.getGrandTotal() != null) {
                spent = spent.add(sale.getGrandTotal());
            }
        }

        Map<String, Object> row = new LinkedHashMap<>();
        row.put("id", customer.getId());
        row.put("customerName", customer.getName());
        row.put("email", customer.getEmail());
        row.put("phone", customer.getMobileNumber());
        row.put("totalOrders", onlineCount + storeCount);
        row.put("onlineOrders", onlineCount);
        row.put("inStoreSales", storeCount);
        row.put("totalSpent", spent);
        row.put("channel", onlineCount > 0 && storeCount > 0 ? "BOTH"
                : onlineCount > 0 ? "ONLINE" : "IN_STORE");
        return row;
    }
}
