package nmk_backend.dto;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import nmk_backend.entity.Order;
import nmk_backend.entity.OrderItem;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

public record PosCustomerOrderHistoryResponse(
        Long id,
        String customerName,
        BigDecimal totalAmount,
        String paymentStatus,
        String orderStatus,
        LocalDateTime orderDate,
        List<ItemResponse> items
) {
    public record ItemResponse(
            Long id,
            String productName,
            Integer quantity,
            String prescriptionType,
            String lensType,
            Boolean photochromic,
            Map<String, Object> prescription
    ) {
        private static final ObjectMapper JSON = new ObjectMapper();

        private static ItemResponse from(OrderItem item) {
            return new ItemResponse(
                    item.getId(),
                    item.getProductName(),
                    item.getQuantity(),
                    item.getPrescriptionType(),
                    item.getLensType(),
                    item.getPhotochromic(),
                    parsePrescription(item.getPrescriptionJson())
            );
        }

        private static Map<String, Object> parsePrescription(String value) {
            if (value == null || value.isBlank()) return null;
            try {
                return JSON.readValue(value, new TypeReference<Map<String, Object>>() {});
            } catch (Exception ignored) {
                return null;
            }
        }
    }

    public static PosCustomerOrderHistoryResponse from(Order order) {
        return new PosCustomerOrderHistoryResponse(
                order.getId(),
                order.getCustomerName(),
                order.getTotalAmount(),
                order.getPaymentStatus(),
                order.getOrderStatus(),
                order.getOrderDate(),
                order.getItems().stream().map(ItemResponse::from).toList()
        );
    }
}
