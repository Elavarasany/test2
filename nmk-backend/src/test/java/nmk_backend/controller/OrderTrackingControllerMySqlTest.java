package nmk_backend.controller;

import nmk_backend.dto.OrderTrackingResponse;
import nmk_backend.entity.Order;
import nmk_backend.entity.OrderItem;
import nmk_backend.repository.OrderRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.ActiveProfiles;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
@ActiveProfiles("mysql-test")
class OrderTrackingControllerMySqlTest {

    @Autowired
    private OrderRepository orderRepository;

    @Test
    void publicTrackingLoadsItemsAfterRepositoryTransactionClosesAndDisablesCaching() {
        String token = UUID.randomUUID().toString().replace("-", "");
        Order order = new Order();
        order.setCustomerName("Tracking Test Customer");
        order.setCity("Avalurpet");
        order.setTotalAmount(new BigDecimal("1499.00"));
        order.setPaymentStatus("PAID");
        order.setOrderStatus("CONFIRMED");
        order.setTrackingToken(token);

        OrderItem item = new OrderItem();
        item.setProductName("Tracking Test Frame");
        item.setQuantity(1);
        item.setPrice(new BigDecimal("1499.00"));
        item.setOrder(order);
        order.setItems(new ArrayList<>(List.of(item)));
        orderRepository.saveAndFlush(order);

        // Invoke after saveAndFlush has returned, with no test transaction keeping
        // the persistence context open. This reproduces production open-in-view=false.
        var response = new OrderTrackingController(orderRepository).trackOrder(token);

        assertEquals(HttpStatus.OK, response.getStatusCode());
        OrderTrackingResponse body = (OrderTrackingResponse) response.getBody();
        assertNotNull(body);
        assertEquals(1, body.items().size());
        assertEquals("Tracking Test Frame", body.items().get(0).productName());
        assertTrue(response.getHeaders().getCacheControl().contains("no-store"));
    }
}
