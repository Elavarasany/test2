package nmk_backend.dto;

import nmk_backend.entity.Order;
import nmk_backend.entity.OrderItem;
import nmk_backend.dto.PrescriptionResponseSanitizer;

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
            return PrescriptionResponseSanitizer.fromJson(value);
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
